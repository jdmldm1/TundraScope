package com.autoscope.obd

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * Stands in for the adapter in demo mode and in tests. It answers raw ELM327 commands, so demo mode
 * exercises the same requests, decoding and alerts as a real drive.
 */
class SimulatedTundra(
    private val clock: () -> Long = System::currentTimeMillis,
    private val latencyMs: Long = 15,
    private val random: Random = Random.Default,
    /** Overrides the simulated transmission pan temperature (°F). */
    private val panOverride: ((Long) -> Float)? = null
) : ObdTransport {

    private var header = "7DF"
    private var lastMs = clock()
    private var mph = 0f
    private var accelerating = true
    private var pan = 182f
    private var converter = 188f
    private val startMs = clock()
    private var codesPresent = true

    override suspend fun command(cmd: String): String {
        if (latencyMs > 0) delay(latencyMs)
        advance()
        return when {
            cmd == "ATDPN" -> "A6"
            cmd == "ATRV" -> "%.1fV".format(13.9f + random.nextFloat() * 0.3f)
            cmd.startsWith("ATSH") -> { header = cmd.drop(4); "OK" }
            cmd.startsWith("AT") -> "OK"
            header == "7E1" -> transmission(cmd)
            else -> engine(cmd)
        }
    }

    private fun advance() {
        val now = clock()
        val dt = ((now - lastMs) / 1000f).coerceIn(0f, 1f)
        lastMs = now
        if (accelerating) {
            mph += 8.8f * dt
            if (mph >= 72f) accelerating = false
        } else {
            mph -= 6.4f * dt
            if (mph <= 0f) { mph = 0f; accelerating = true }
        }
        converter = (converter + (if (accelerating) 2f else -1.4f) * dt).coerceIn(184f, 238f)
        pan = (pan + (if (accelerating) 0.4f else -0.2f) * dt).coerceIn(180f, 222f)
    }

    private fun gear() = when {
        mph < 14 -> 1; mph < 26 -> 2; mph < 38 -> 3; mph < 48 -> 4; mph < 58 -> 5; else -> 6
    }

    private fun rpm(): Float {
        if (mph < 0.5f) return 650f
        val base = when (gear()) {
            1 -> 850 + mph * 95
            2 -> 1150 + (mph - 14) * 65
            3 -> 1250 + (mph - 26) * 50
            4 -> 1350 + (mph - 38) * 40
            5 -> 1450 + (mph - 48) * 32
            else -> 1550 + (mph - 58) * 22
        }
        return (base + if (accelerating) 420 else -160).coerceIn(650f, 5200f)
    }

    private fun load() = if (accelerating) 55f else 18f

    /** Encodes one PID's data bytes, the reverse of [Sensor.decode]. */
    private fun data(pid: String): String? {
        fun byte(v: Float) = "%02X".format(v.toInt().coerceIn(0, 255))
        fun word(v: Float) = "%04X".format(v.toInt().coerceIn(0, 65535))
        fun celsius(f: Float) = byte((f - 32f) * 5f / 9f + 40f)
        val coolant = 192f + random.nextFloat() * 4f
        return when (pid) {
            "0C" -> word(rpm() * 4f)
            "0D" -> byte(mph / 0.621371f + 0.5f)
            "04" -> byte(load() * 2.55f)
            "11" -> byte(load() * 0.85f * 2.55f)
            "10" -> word(rpm() * load() / 100f * 0.045f * 100f + 300f)
            "05" -> celsius(coolant)
            "0F" -> celsius(95f)
            "46" -> celsius(82f)
            "5C" -> celsius(coolant + 15f)
            "3C" -> word(((800f + mph * 4.5f - 32f) * 5f / 9f + 40f) * 10f)
            "2F" -> byte(73f * 2.55f)
            "0B" -> byte(30f + load())
            "33" -> byte(100f)
            "06" -> byte(128f + random.nextFloat() * 6f - 3f)
            "07" -> byte(130f)
            "44" -> word(32768f)
            "0E" -> byte((64f + 15f) * 2f)
            "1F" -> word((lastMs - startMs) / 1000f)
            else -> null
        }
    }

    private fun engine(cmd: String): String {
        when (cmd) {
            "0100" -> return "4100" + mask(0x00)
            "0120" -> return "4120" + mask(0x20)
            "0140" -> return "4140" + mask(0x40)
            "0101" -> return if (codesPresent) "410181076500" else "410100076565"
            "03" -> return if (codesPresent) "43010420" else "4300"
            "07" -> return "4700"
            "0A" -> return "4A00"
            "04" -> { codesPresent = false; return "44" }
            "020200" -> return if (codesPresent) "4202000420" else "4202000000"
            "2182" -> return "6182" + trans(panOverride?.invoke(lastMs) ?: pan) + trans(converter)
        }
        if (cmd.startsWith("02") && cmd.length == 6) {
            return data(cmd.substring(2, 4))?.let { "42${cmd.drop(2)}$it" } ?: "NO DATA"
        }
        if (cmd.startsWith("01")) {
            val body = cmd.drop(2).chunked(2).mapNotNull { pid -> data(pid)?.let { pid + it } }.joinToString("")
            return if (body.isEmpty()) "NO DATA" else frame("41$body")
        }
        return "NO DATA"
    }

    private fun transmission(cmd: String) = when (cmd) {
        "03" -> "4300"
        "07" -> if (codesPresent) "47010711" else "4700"
        "0A" -> "4A00"
        else -> "NO DATA"
    }

    private fun trans(f: Float) = "%04X".format((((f - 32f) * 5f / 9f + 40f) * 256f).toInt().coerceIn(0, 65535))

    private fun mask(base: Int): String {
        var bits = 0L
        for (i in 1..32) {
            val pid = base + i
            // The last bit of each block says whether the next block exists.
            val present = if (i == 32) base < 0x40 else pid == 0x01 || data("%02X".format(pid)) != null
            if (present) bits = bits or (1L shl (32 - i))
        }
        return "%08X".format(bits)
    }

    /** Splits long replies into numbered CAN frames the way a real adapter prints them. */
    private fun frame(hex: String): String {
        if (hex.length <= 14) return hex
        val lines = mutableListOf("%03X".format(hex.length / 2), "0:" + hex.take(12))
        hex.drop(12).chunked(14).forEachIndexed { i, chunk ->
            lines += "%X:".format((i + 1) % 16) + chunk.padEnd(14, '0')
        }
        return lines.joinToString("\r")
    }
}

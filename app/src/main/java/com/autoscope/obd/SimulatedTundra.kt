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
    private val panOverride: ((Long) -> Float)? = null,
    /** Sits still with the engine idling. */
    var parked: Boolean = false
) : ObdTransport {

    private var header = "7DF"
    private var receive = "" // blank means the adapter's own filter, which only passes 7E8-7EF
    private var extended = ""
    private var tester = "F1"
    private var flowHeader = ""
    private var flowData = ""
    private var flowMode = "0"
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
            cmd.startsWith("ATCRA") -> { receive = cmd.drop(5); "OK" }
            cmd == "ATAR" -> { receive = ""; "OK" }
            cmd.startsWith("ATCEA") -> { extended = cmd.drop(5); "OK" }
            cmd.startsWith("ATTA") -> { tester = cmd.drop(4); "OK" }
            cmd.startsWith("ATFCSH") -> { flowHeader = cmd.drop(6); "OK" }
            cmd.startsWith("ATFCSD") -> { flowData = cmd.drop(6); "OK" }
            cmd.startsWith("ATFCSM") -> {
                if (cmd != "ATFCSM0" && (flowHeader.isEmpty() || flowData.isEmpty())) return "?"
                flowMode = cmd.drop(6)
                "OK"
            }
            cmd.startsWith("AT") -> "OK"
            !header.startsWith("7E") && header != "7DF" -> bodyModule(cmd)
            // Setup left over from another module would stop the engine's replies getting through.
            receive.isNotEmpty() || extended.isNotEmpty() -> "NO DATA"
            header == "7E1" -> transmission(cmd)
            else -> engine(cmd)
        }
    }

    private fun advance() {
        val now = clock()
        val dt = ((now - lastMs) / 1000f).coerceIn(0f, 1f)
        lastMs = now
        if (parked) {
            mph = 0f
        } else if (accelerating) {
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
    private fun airflow() = rpm() * load() / 100f * 0.045f + 3f
    private fun locked() = gear() >= 4 && !accelerating
    private fun fahrenheit(celsiusOffset: Float, f: Float) = (f - 32f) * 5f / 9f + celsiusOffset

    /** Encodes one PID's data bytes, the reverse of [Sensor.decode]. */
    private fun data(pid: String): String? {
        fun byte(v: Float) = "%02X".format(v.toInt().coerceIn(0, 255))
        fun word(v: Float) = "%04X".format(v.toInt().coerceIn(0, 65535))
        fun celsius(f: Float) = byte(fahrenheit(40f, f))
        fun catalyst(f: Float) = word(fahrenheit(40f, f + mph * 4.5f) * 10f)
        fun wideband() = word(32768f * (0.98f + random.nextFloat() * 0.04f)) + "6666"
        val coolant = 192f + random.nextFloat() * 4f
        return when (pid) {
            "0C" -> word(rpm() * 4f)
            "0D" -> byte(mph / 0.621371f + 0.5f)
            "04" -> byte(load() * 2.55f)
            "11" -> byte(load() * 0.85f * 2.55f)
            "10" -> word(airflow() * 100f)
            "05" -> celsius(coolant)
            "0F" -> celsius(95f)
            "46" -> celsius(82f)
            "3C" -> catalyst(800f)
            "3D" -> catalyst(790f)
            "3E" -> catalyst(740f)
            "3F" -> catalyst(735f)
            "2F" -> byte(73f * 2.55f)
            "33" -> byte(100f)
            "08" -> byte(128f + random.nextFloat() * 6f - 3f)
            "09" -> byte(129f)
            "24", "28" -> wideband()
            "15", "19" -> byte(130f + random.nextFloat() * 10f) + "FF"
            "31" -> word(2_400f)
            "42" -> word(13_900f + random.nextFloat() * 200f)
            "49" -> byte(load() * 0.8f * 2.55f)
            "62" -> byte(125f + load() * 0.9f)
            "63" -> word(544f)
            "9D" -> word(airflow() / 14.7f * 50f).let { it + it }
            "A6" -> "%08X".format(965_606L) // 60,000 miles in tenths of a kilometer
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
            "0100", "0120", "0140", "0160", "0180", "01A0" -> return "41" + cmd.drop(2) + mask(cmd.drop(2).toInt(16))
            "0101" -> return if (codesPresent) "410181076500" else "410100076565"
            "03" -> return if (codesPresent) "43010420" else "4300"
            "07" -> return "4700"
            "0A" -> return "4A00"
            "04" -> { codesPresent = false; return "44" }
            "020200" -> return if (codesPresent) "4202000420" else "4202000000"
            "2182" -> return "6182" + trans(panOverride?.invoke(lastMs) ?: pan) + trans(converter)
            "2185" -> return "6185%02X%s".format(gear(), if (locked()) "8018" else "0010")
            "2181" -> return "6181%02X00".format((rpm() * (if (locked()) 1f else 0.94f) / 50f).toInt())
            "2151" -> return frame("6151" + "00".repeat(9) + "%02X".format(fahrenheit(40f, 205f).toInt()) + "00".repeat(23))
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

    /** Cabin and tire modules. They only get through if the adapter was set up for that module. */
    private fun bodyModule(cmd: String): String {
        if (receive != "%03X".format(header.toInt(16) + 8)) return "NO DATA"
        // The rest of a long reply only follows if the adapter asks for it at the right address.
        val askedForMore = flowMode == "1" && flowHeader == header && flowData == extended + "300000"
        if (cmd.take(2) in listOf("13", "19")) return moduleCodes(cmd, askedForMore)
        return when {
            header == "750" && cmd == "2130" && extended == "2A" && tester == "2A" -> {
                val tires = listOf(33f, 33.5f, 32f, 32.5f).joinToString("") { "%02X".format(((it / 14.5038f + 0.5f) * 58f).toInt()) }
                "007\r0:6130" + tires.take(6) + if (askedForMore) "\r1:" + tires.drop(6) + "0000000000" else ""
            }
            header == "750" && cmd == "2116" && extended == "2A" && tester == "2A" ->
                "007\r0:61164748" + "4849" + if (askedForMore) "\r1:FF000000000000" else ""
            extended.isNotEmpty() -> "NO DATA"
            header == "7B0" -> stability(cmd)
            header == "7C0" && cmd == "2113" -> "61138B"
            header == "7C0" && cmd == "2141" -> "61412D"
            header == "7C4" && cmd == "214B" -> "614B61"
            header == "7C4" && cmd == "213C" -> "613C0C"
            header == "7C4" && cmd == "2144" -> "614407"
            header == "7C4" && cmd == "2141" -> "61415A"
            header == "7C4" && cmd == "2143" -> "614319"
            header == "7C4" && cmd == "2121" -> "6121%02X".format((fahrenheit(6.5f, 72f) * 4f).toInt())
            else -> "NO DATA"
        }
    }

    private fun stability(cmd: String): String {
        val slowing = !accelerating && mph > 0f
        return when (cmd) {
            "2103" -> "6103" + "%02X".format((mph / 0.621371f / 1.28f).toInt()).repeat(4)
            "2147" -> "6147" + (if (parked) "0000" else if (slowing) "FEF2" else "0214") + "837FE2" // side, forward, turning, steering -3°
            "211F" -> if (slowing) "611F8020" else "611F0000"
            "213D" -> "613D0008"
            "215A" -> "615A0000"
            "215F" -> "615F0000"
            else -> "NO DATA"
        }
    }

    /** Each module understands one way of asking and refuses the others, as real ones do. */
    private fun moduleCodes(cmd: String, askedForMore: Boolean): String {
        val (request, reply) = when (header + extended) {
            "7B0" -> "1380" to "53015201"
            "780" -> "1380" to "5300"
            "7C0" -> "19020D" to "59020D"
            "7C4" -> "1381" to "5300"
            "7B3" -> "1380" to "5300"
            "7D0" -> "" to "" // answers, but not to anything the app knows
            "7502A" -> if (tester != "2A") return "NO DATA" else
                "1380" to "008\r0:530361216122" + if (askedForMore) "\r1:61230000000000" else ""
            else -> return "NO DATA"
        }
        return if (cmd == request) reply else "7F${cmd.take(2)}11"
    }

    private fun trans(f: Float) = "%04X".format((fahrenheit(40f, f) * 256f).toInt().coerceIn(0, 65535))

    private fun mask(base: Int): String {
        var bits = 0L
        for (i in 1..32) {
            val pid = base + i
            // The last bit of each block says whether the next block exists.
            val present = if (i == 32) base < 0xA0 else pid == 0x01 || data("%02X".format(pid)) != null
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

package com.autoscope.obd

/**
 * Pure decoding of ELM327 responses into engineering units.
 * No Android or state dependencies, so every formula can be unit tested.
 */
object ObdDecoder {

    private val HEX = Regex("[0-9A-F]+")
    private val LENGTH_LINE = Regex("[0-9A-F]{3}")
    private val FRAME_LINE = Regex("([0-9A-F]):([0-9A-F]*)")

    /**
     * Splits a raw adapter reply into one hex string per ECU message. Joins the numbered lines of
     * multi-frame CAN replies, trims their padding, and drops status text such as "NO DATA".
     */
    fun messages(response: String): List<String> {
        val done = mutableListOf<String>()
        var frames: StringBuilder? = null
        var expected = 0

        fun flush() {
            frames?.let { done += if (expected > 0) it.toString().take(expected * 2) else it.toString() }
            frames = null
            expected = 0
        }

        for (raw in response.uppercase().replace("SEARCHING...", "").split('\r', '\n', '>')) {
            val line = raw.replace(" ", "").trim()
            if (line.isEmpty()) continue
            val frame = FRAME_LINE.matchEntire(line)
            when {
                frame != null -> {
                    val current = frames ?: StringBuilder().also { frames = it }
                    current.append(frame.groupValues[2])
                }
                LENGTH_LINE.matches(line) -> {
                    flush()
                    expected = line.toInt(16)
                    frames = StringBuilder()
                }
                HEX.matches(line) -> {
                    flush()
                    done += line
                }
                else -> flush()
            }
        }
        flush()
        return done.filter { it.isNotEmpty() }
    }

    /**
     * The data bytes following [header] (e.g. "410C" = mode 01, PID 0C) in the first message that
     * starts with it. Null if no message matches or the data is shorter than [byteCount].
     */
    fun payload(response: String, header: String, byteCount: Int): IntArray? {
        val bytes = payload(response, header) ?: return null
        return if (bytes.size < byteCount) null else bytes.copyOf(byteCount)
    }

    fun payload(response: String, header: String): IntArray? =
        messages(response).firstOrNull { it.startsWith(header) }?.let { bytes(it.substring(header.length)) }

    fun bytes(hex: String): IntArray =
        IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }

    fun decode(sensor: Sensor, response: String): Float? =
        payload(response, "41${sensor.pid}", sensor.byteCount)?.let(sensor.decode)

    /** Decodes a reply holding several PIDs back to back: 41 0C aa bb 0D cc ... */
    fun decodeBatch(response: String, requested: List<Sensor>): Map<Sensor, Float> {
        val result = mutableMapOf<Sensor, Float>()
        for (message in messages(response)) {
            if (!message.startsWith("41")) continue
            var i = 2
            while (i + 2 <= message.length) {
                val pid = message.substring(i, i + 2)
                val sensor = requested.find { it.pid == pid } ?: break
                val end = i + 2 + sensor.byteCount * 2
                if (end > message.length) break
                result[sensor] = sensor.decode(bytes(message.substring(i + 2, end)))
                i = end
            }
        }
        return result
    }

    /** PIDs flagged in a "supported PIDs" reply. [base] is 00, 20, 40 and so on. */
    fun supportedPids(response: String, base: Int): Set<String> {
        val mask = payload(response, String.format("41%02X", base), 4) ?: return emptySet()
        return (0 until 32)
            .filter { mask[it / 8] and (0x80 shr (it % 8)) != 0 }
            .map { String.format("%02X", base + it + 1) }
            .toSet()
    }

    private val GEARS = listOf("1st", "2nd", "3rd", "4th", "5th", "6th OD")

    /** The gear the transmission reports, or one estimated from road speed and marked with "~". */
    fun gearText(reported: Float, mph: Float): String = when {
        mph.isNaN() -> Units.NO_DATA
        mph < 0.5f -> "Park/Stop"
        !reported.isNaN() -> GEARS.getOrNull(reported.toInt() - 1) ?: Units.NO_DATA
        else -> "~" + GEARS[listOf(14f, 26f, 38f, 48f, 58f).count { mph >= it }]
    }
}

package com.autoscope.obd

/**
 * Pure decoding of ELM327 mode-01 responses into engineering units.
 * No Android or state dependencies, so every formula can be unit tested.
 */
object ObdDecoder {

    private val NON_HEX = Regex("[^A-F0-9]")

    /**
     * Extracts [byteCount] data bytes that follow [header] (e.g. "410C" = mode 01, PID 0C).
     * Whitespace and echoes are ignored. Returns null if the header is absent or the response is truncated.
     */
    fun payload(response: String, header: String, byteCount: Int): IntArray? {
        val clean = response.replace(NON_HEX, "")
        val idx = clean.indexOf(header)
        val start = idx + header.length
        if (idx == -1 || clean.length < start + byteCount * 2) return null
        return IntArray(byteCount) { clean.substring(start + it * 2, start + it * 2 + 2).toInt(16) }
    }

    fun rpm(response: String): Float? =
        payload(response, "410C", 2)?.let { (it[0] * 256 + it[1]) / 4f }

    fun speedMph(response: String): Float? =
        payload(response, "410D", 1)?.let { it[0] * 0.621371f }

    fun coolantF(response: String): Float? =
        payload(response, "4105", 1)?.let { ((it[0] - 40f) * 9f / 5f) + 32f }

    /** Engine load (PID 04) and fuel level (PID 2F) share the same 0-255 -> 0-100% scaling. */
    fun engineLoadPercent(response: String): Float? = percent(response, "4104")

    fun fuelLevelPercent(response: String): Float? = percent(response, "412F")

    fun manifoldPressurePsi(response: String): Float? =
        payload(response, "410B", 1)?.let { it[0] * 0.145038f }

    /** Estimated gear from road speed, using 6-speed AB60E/F ratios. */
    fun gearForMph(mph: Float): String = when {
        mph < 0.5f -> "Park/Stop"
        mph < 14f -> "1st"
        mph < 26f -> "2nd"
        mph < 38f -> "3rd"
        mph < 48f -> "4th"
        mph < 58f -> "5th"
        else -> "6th OD"
    }

    private fun percent(response: String, header: String): Float? =
        payload(response, header, 1)?.let { (it[0] * 100f) / 255f }
}

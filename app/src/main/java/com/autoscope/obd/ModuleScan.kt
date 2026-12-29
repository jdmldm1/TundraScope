package com.autoscope.obd

import java.util.Date

/**
 * A control unit other than the engine and transmission. Several share one address and are told
 * apart by an extra byte, [sub].
 */
data class VehicleModule(val name: String, val header: String, val sub: String = "", val expected: Boolean = false) {
    val address: String get() = if (sub.isEmpty()) header else "$header/$sub"

    /** Adapter commands to reach it, including how to ask for the rest of a long reply. */
    val setup: String
        get() = "ATFCSH$header;ATFCSD${sub}300000;ATFCSM1" + if (sub.isEmpty()) "" else ";ATCEA$sub;ATTA$sub"
    val teardown: String get() = if (sub.isEmpty()) "ATFCSM0" else "ATCEA;ATFCSM0;ATTAF1"

    companion object {
        /** [expected] ones answered on recorded 2021 Tundras. The rest exist on other Toyotas. */
        val KNOWN = listOf(
            VehicleModule("ABS and stability control", "7B0", expected = true),
            VehicleModule("Airbags", "780", expected = true),
            VehicleModule("Tire pressure", "750", "2A", expected = true),
            VehicleModule("Instrument cluster", "7C0", expected = true),
            VehicleModule("Climate control", "7C4", expected = true),
            VehicleModule("Body computer", "750", "40"),
            VehicleModule("Front radar", "750", "0F"),
            VehicleModule("Front camera", "750", "6D"),
            VehicleModule("Network gateway", "750", "5F"),
            VehicleModule("Telematics", "750", "C7")
        )
        private val NAMES = mapOf(
            "7A0" to "Power steering", "7A1" to "Power steering", "7B3" to "Steering angle sensor",
            "784" to "Airbags, second unit", "791" to "Driving support", "7D0" to "Radio and display"
        )

        /** Every other address a module could use. 750 is shared, and 7E0-7E7 belong to the engine side. */
        val UNKNOWN: List<VehicleModule> = (0x700..0x7D7).filter { it and 0xF < 8 }
            .map { "%03X".format(it) }
            .filter { header -> header != "750" && KNOWN.none { it.header == header } }
            .map { VehicleModule(NAMES[it] ?: "Module $it", it) }
    }
}

/** What one module said to each request in [REQUESTS]. */
data class ModuleResult(val module: VehicleModule, val replies: List<Pair<String, String>>) {
    val answered: Boolean = replies.any { (_, reply) -> ObdDecoder.messages(reply).isNotEmpty() }

    /** Null when nothing it said could be read with confidence, which is not the same as no codes. */
    val codes: List<String>? = replies.mapNotNull { (_, reply) -> DtcDecoder.moduleCodes(reply) }
        .ifEmpty { null }?.flatten()?.distinct()

    companion object {
        /**
         * The ways of asking for codes that worked on the user's 2021 Tundra. Plain 13 is left out on purpose:
         * the climate control answered it with "no codes" while 1380 gave one. What 80 and 81 select isn't
         * published. Services 13 and 19 only read; the ones that clear are 04 and 14.
         */
        val REQUESTS = listOf("1380", "1381", "19020D")
    }
}

/** [stopped] says why the scan ended early, if it did. */
data class ModuleScan(val results: List<ModuleResult>, val stopped: String?, val demo: Boolean, val timeMs: Long) {

    /** Codes first, then how every system answered. */
    fun sections(): List<Section> {
        val found = results.filter { !it.codes.isNullOrEmpty() }
        val status = results.map { r ->
            when {
                !r.answered -> Line(r.module.name, "No answer")
                r.codes == null -> Line(r.module.name, "Not readable", "It answered, but not in a form this app understands yet.")
                r.codes.isEmpty() -> Line(r.module.name, "No codes")
                else -> Line(r.module.name, if (r.codes.size == 1) "1 code" else "${r.codes.size} codes", alert = true)
            }
        }
        return listOfNotNull(stopped?.let { Section("Scan stopped early", it.replaceFirstChar(Char::uppercase)) }) +
            found.map { r -> Section(r.module.name, r.codes!!.map { Line(it, note = DtcDecoder.describe(it.take(5))) }) } +
            Section("Other systems", status) +
            if (found.isEmpty()) emptyList()
            else listOf(Section("About these codes", "These systems don't say whether a code is current or left over from an old event."))
    }

    /** Raw replies, for working out how each module reports its codes. Holds nothing that identifies the truck. */
    fun log(): String = buildString {
        appendLine("TundraScope system scan, ${Date(timeMs)}" + if (demo) " - DEMO DATA" else "")
        stopped?.let { appendLine("Stopped early: $it") }
        for (r in results) {
            appendLine("\n${r.module.address}  ${r.module.name}")
            for ((request, reply) in r.replies) appendLine("  $request > ${reply.replace(Regex("[\\r\\n]+"), " | ").ifBlank { "(nothing)" }}")
        }
    }
}

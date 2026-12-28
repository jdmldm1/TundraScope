package com.autoscope.obd

enum class CodeStatus(val label: String) { STORED("Stored"), PENDING("Pending"), PERMANENT("Permanent") }

data class TroubleCode(val code: String, val status: CodeStatus) {
    val description: String get() = DtcDecoder.describe(code)
}

data class Monitor(val name: String, val complete: Boolean)

data class Readiness(val checkEngineLight: Boolean, val codeCount: Int, val monitors: List<Monitor>) {
    val ready: Boolean get() = monitors.all { it.complete }
}

data class FreezeFrame(val code: String, val values: Map<Sensor, Float>)

data class DiagnosticReport(
    val codes: List<TroubleCode>,
    val readiness: Readiness?,
    val freezeFrame: FreezeFrame?
)

/** Pure decoding of trouble-code replies (SAE J1979 / J2012). */
object DtcDecoder {

    fun code(a: Int, b: Int): String =
        "${"PCBU"[a shr 6]}${(a shr 4) and 0x3}" + String.format("%X%02X", a and 0xF, b)

    /**
     * Codes in a mode 03, 07 or 0A reply. On CAN the byte after the mode is a count;
     * older protocols go straight to the codes.
     */
    fun codes(response: String, status: CodeStatus, isCan: Boolean): List<TroubleCode> {
        val header = when (status) {
            CodeStatus.STORED -> "43"
            CodeStatus.PENDING -> "47"
            CodeStatus.PERMANENT -> "4A"
        }
        return ObdDecoder.messages(response)
            .filter { it.startsWith(header) }
            .flatMap { message ->
                val data = ObdDecoder.bytes(message.drop(2))
                val pairs = if (isCan) data.drop(1).take((data.firstOrNull() ?: 0) * 2) else data.toList()
                pairs.chunked(2).filter { it.size == 2 && (it[0] != 0 || it[1] != 0) }.map { TroubleCode(code(it[0], it[1]), status) }
            }
            .distinct()
    }

    /** Mode 01 PID 01, spark-ignition layout. */
    fun readiness(response: String): Readiness? {
        val d = ObdDecoder.payload(response, "4101", 4) ?: return null
        val continuous = listOf("Misfire", "Fuel system", "Components").mapIndexedNotNull { bit, name ->
            if (d[1] shr bit and 1 == 1) Monitor(name, d[1] shr (bit + 4) and 1 == 0) else null
        }
        val perTrip = listOf(
            "Catalyst", "Heated catalyst", "EVAP", "Secondary air", null, "O2 sensor", "O2 heater", "EGR / VVT"
        ).mapIndexedNotNull { bit, name ->
            if (name != null && d[2] shr bit and 1 == 1) Monitor(name, d[3] shr bit and 1 == 0) else null
        }
        return Readiness(d[0] and 0x80 != 0, d[0] and 0x7F, continuous + perTrip)
    }

    fun describe(code: String): String = DESCRIPTIONS[code] ?: when {
        code.startsWith("P03") -> "Ignition or misfire fault"
        code.startsWith("P07") || code.startsWith("P27") -> "Transmission fault"
        code.startsWith("C") -> "Chassis fault (brakes, stability, suspension)"
        code.startsWith("B") -> "Body fault"
        code.startsWith("U") -> "Communication fault between modules"
        code.startsWith("P1") -> "Toyota-specific powertrain fault"
        else -> "Powertrain fault"
    }

    private val DESCRIPTIONS = mapOf(
        "P0101" to "Mass Air Flow Sensor Range/Performance",
        "P0102" to "Mass Air Flow Sensor Circuit Low",
        "P0113" to "Intake Air Temperature Circuit High",
        "P0118" to "Engine Coolant Temperature Circuit High",
        "P0125" to "Insufficient Coolant Temperature for Closed Loop",
        "P0128" to "Coolant Below Thermostat Regulating Temperature",
        "P0171" to "System Too Lean (Bank 1)",
        "P0172" to "System Too Rich (Bank 1)",
        "P0174" to "System Too Lean (Bank 2)",
        "P0175" to "System Too Rich (Bank 2)",
        "P0300" to "Random/Multiple Cylinder Misfire Detected",
        "P0301" to "Cylinder 1 Misfire Detected",
        "P0302" to "Cylinder 2 Misfire Detected",
        "P0303" to "Cylinder 3 Misfire Detected",
        "P0304" to "Cylinder 4 Misfire Detected",
        "P0305" to "Cylinder 5 Misfire Detected",
        "P0306" to "Cylinder 6 Misfire Detected",
        "P0307" to "Cylinder 7 Misfire Detected",
        "P0308" to "Cylinder 8 Misfire Detected",
        "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1)",
        "P0430" to "Catalyst System Efficiency Below Threshold (Bank 2)",
        "P0441" to "EVAP System Incorrect Purge Flow",
        "P0442" to "EVAP System Small Leak Detected",
        "P0455" to "EVAP System Large Leak Detected",
        "P0456" to "EVAP System Very Small Leak Detected",
        "P0500" to "Vehicle Speed Sensor Malfunction",
        "P0705" to "Transmission Range Sensor Circuit Malfunction (PRNDL)",
        "P0711" to "Transmission Fluid Temperature Sensor Performance",
        "P0741" to "Torque Converter Clutch Performance / Stuck Off",
        "P2714" to "Pressure Control Solenoid 'D' Performance / Stuck Off"
    )
}

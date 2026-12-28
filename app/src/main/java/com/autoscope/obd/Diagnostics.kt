package com.autoscope.obd

enum class CodeStatus(val label: String) { STORED("Stored"), PENDING("Pending"), PERMANENT("Permanent") }

data class TroubleCode(val code: String, val status: CodeStatus) {
    val description: String get() = DtcDecoder.describe(code)
}

data class Monitor(val name: String, val complete: Boolean)

data class Readiness(val checkEngineLight: Boolean, val monitors: List<Monitor>)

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

    /**
     * Codes in another module's reply to one of [ModuleResult.REQUESTS]. Null unless the reply's length
     * matches its own layout exactly, so an unfamiliar reply is never passed off as "no codes".
     */
    fun moduleCodes(response: String): List<String>? = ObdDecoder.messages(response).firstNotNullOfOrNull { message ->
        val d = ObdDecoder.bytes(message)
        when (d.firstOrNull()) {
            0x53 -> counted(d) // count, then two bytes a code
            0x59 -> { // two bytes, a failure type and a status (ISO 14229)
                if (d.size < 3 || d[1] != 0x02 || (d.size - 3) % 4 != 0) null
                else d.drop(3).chunked(4).map { code(it[0], it[1]) + String.format("-%02X", it[2]) }
            }
            else -> null
        }
    }

    private fun counted(d: IntArray): List<String>? {
        if (d.size < 2 || d.size != 2 + d[1] * 2) return null
        val pairs = d.drop(2).chunked(2)
        return if (pairs.any { it[0] == 0 && it[1] == 0 }) null else pairs.map { code(it[0], it[1]) }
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
        return Readiness(d[0] and 0x80 != 0, continuous + perTrip)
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
        "P2714" to "Pressure Control Solenoid 'D' Performance / Stuck Off",
        "B1324" to "Radio Lost Communication With the Instrument Cluster",
        "B15DB" to "Radio Fault (see Toyota bulletin T-SB-0146-19, a radio software update)",
        "B1442" to "Air Inlet Damper Motor Circuit (fresh air / recirculation door)",
        "C0200" to "Right Front Wheel Speed Sensor Signal",
        "C0205" to "Left Front Wheel Speed Sensor Signal",
        "C0210" to "Right Rear Wheel Speed Sensor Signal",
        "C0215" to "Left Rear Wheel Speed Sensor Signal",
        "C1201" to "Engine Control System Fault (stability control switches off until it's fixed)",
        "C1223" to "ABS Control System Malfunction",
        "C1241" to "Low or High Supply Voltage to the ABS",
        "C1249" to "Stop Light Switch Circuit Open",
        "C2121" to "No Signal From Tire Sensor 1",
        "C2122" to "No Signal From Tire Sensor 2",
        "C2123" to "No Signal From Tire Sensor 3",
        "C2124" to "No Signal From Tire Sensor 4",
        "C2171" to "Tire Sensors Not Registered",
        "U0100" to "Lost Communication With the Engine Computer",
        "U0121" to "Lost Communication With the ABS Module"
    )
}

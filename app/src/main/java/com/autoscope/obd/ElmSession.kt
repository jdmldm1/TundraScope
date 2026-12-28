package com.autoscope.obd

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** One request/reply exchange with an ELM327 adapter. Replies keep their line breaks. */
interface ObdTransport {
    suspend fun command(cmd: String): String
}

private typealias SlowJob = suspend (MutableMap<Sensor, Float>, MutableMap<String, Float>) -> Unit

class Readings(val sensors: Map<Sensor, Float>, val custom: Map<String, Float>)

/**
 * The conversation with the vehicle: setup, sensor discovery, polling and diagnostics.
 * Used for both the real adapter and the demo simulator, so they can't behave differently.
 */
class ElmSession(
    private val link: ObdTransport,
    private val customPids: () -> List<CustomPid>
) {
    private val lock = Mutex()
    private var isCan = false
    private var directEcu = false
    private var canBatch = false
    private var batchFailures = 0
    private var round = 0

    private val customWorked = mutableSetOf<String>()
    private val customFailures = mutableMapOf<String, Int>()

    var supported: Set<Sensor> = emptySet()
        private set

    suspend fun open() = lock.withLock {
        link.command("ATZ")
        delay(500)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) link.command(c)

        // The first request makes the adapter search for the vehicle's protocol.
        if (ObdDecoder.payload(link.command("0100"), "4100", 4) == null) {
            throw IOException("No reply from the vehicle. Is the ignition on?")
        }
        val protocol = link.command("ATDPN").trim().lastOrNull()
        isCan = protocol in '6'..'9'
        directEcu = protocol == '6' || protocol == '8'
        canBatch = isCan
        // Ask the engine ECU directly so other modules' replies don't get mixed in.
        if (directEcu) link.command("ATSH$ENGINE")

        val pids = mutableSetOf<String>()
        for (base in listOf(0x00, 0x20, 0x40, 0x60)) {
            if (base != 0 && String.format("%02X", base) !in pids) break
            pids += ObdDecoder.supportedPids(link.command(String.format("01%02X", base)), base)
        }
        supported = Sensor.values().filter { it.pid in pids }.toSet()
    }

    /** One polling round: the fast sensors, plus one slower item in rotation unless [fastOnly]. */
    suspend fun poll(fastOnly: Boolean = false): Readings = lock.withLock {
        val sensors = readSensors(Sensor.FAST.filter { it in supported }).toMutableMap()
        val custom = mutableMapOf<String, Float>()

        // While the engine is off, watch the battery every round so the dip during cranking is caught.
        val engineOff = sensors[Sensor.RPM] == 0f
        if (engineOff) readBattery()?.let { sensors[Sensor.BATTERY] = it }

        if (!fastOnly) {
            val jobs = slowJobs()
            jobs[round++ % jobs.size](sensors, custom)
        }
        Readings(sensors, custom)
    }

    private fun slowJobs(): List<SlowJob> {
        val standard = Sensor.SLOW.filter { it in supported }.chunked(6).map<List<Sensor>, SlowJob> { group ->
            { sensors, _ -> sensors += readSensors(group) }
        }
        val battery: SlowJob = { sensors, _ -> readBattery()?.let { sensors[Sensor.BATTERY] = it } }
        val custom = customPids()
            .filter { it.enabled && (it.id in customWorked || (customFailures[it.key()] ?: 0) < MAX_CUSTOM_FAILURES) }
            .groupBy { listOf(it.header, it.request, it.before, it.after) }
            .values
            .map<List<CustomPid>, SlowJob> { group -> { sensors, values -> readCustom(group, sensors, values) } }
        return standard + battery + custom
    }

    /** Editing a request gives it a fresh set of attempts. */
    private fun CustomPid.key() = "$header/$request/$before/$formula"

    private suspend fun readSensors(sensors: List<Sensor>): Map<Sensor, Float> {
        if (sensors.isEmpty()) return emptyMap()
        if (canBatch && sensors.size > 1) {
            val result = ObdDecoder.decodeBatch(link.command("01" + sensors.joinToString("") { it.pid!! }), sensors)
            if (result.isNotEmpty()) {
                batchFailures = 0
                return result
            }
            // Some cheap adapters can't combine requests, so go back to one at a time.
            if (++batchFailures >= MAX_BATCH_FAILURES) canBatch = false
        }
        return sensors.mapNotNull { s -> ObdDecoder.decode(s, link.command("01${s.pid}"))?.let { s to it } }.toMap()
    }

    private suspend fun readBattery(): Float? =
        link.command("ATRV").replace(Regex("[^0-9.]"), "").toFloatOrNull()?.takeIf { it in 3f..20f }

    private suspend fun readCustom(group: List<CustomPid>, sensors: MutableMap<Sensor, Float>, custom: MutableMap<String, Float>) {
        val response = requestCustom(group.first())
        for (pid in group) {
            val value = pid.evaluate(response)
            val target = value?.let { pid.targetValue(it) }
            if (value == null || (pid.target != null && target == null)) {
                customFailures[pid.key()] = (customFailures[pid.key()] ?: 0) + 1
                continue
            }
            customWorked += pid.id
            custom[pid.id] = value
            pid.target?.let { sensors[it] = target!! }
        }
    }

    private suspend fun requestCustom(pid: CustomPid): String {
        if (!directEcu) return ""
        val otherEcu = pid.header != ENGINE
        try {
            if (otherEcu) link.command("ATSH${pid.header}")
            for (c in CustomPid.commands(pid.before)) link.command(c)
            return link.command(pid.request)
        } finally {
            for (c in CustomPid.commands(pid.after)) link.command(c)
            if (otherEcu) link.command("ATSH$ENGINE")
        }
    }

    /** Runs a custom request once and returns the raw reply, for checking a formula in the app. */
    suspend fun test(pid: CustomPid): String = lock.withLock { requestCustom(pid) }

    suspend fun readDiagnostics(): DiagnosticReport = lock.withLock {
        val codes = mutableListOf<TroubleCode>()
        val ecus = if (directEcu) listOf(ENGINE, TRANSMISSION) else listOf(null)
        try {
            for (ecu in ecus) {
                ecu?.let { link.command("ATSH$it") }
                codes += DtcDecoder.codes(link.command("03"), CodeStatus.STORED, isCan)
                codes += DtcDecoder.codes(link.command("07"), CodeStatus.PENDING, isCan)
                codes += DtcDecoder.codes(link.command("0A"), CodeStatus.PERMANENT, isCan)
            }
        } finally {
            if (directEcu) link.command("ATSH$ENGINE")
        }
        DiagnosticReport(codes.distinct(), DtcDecoder.readiness(link.command("0101")), readFreezeFrame())
    }

    private suspend fun readFreezeFrame(): FreezeFrame? {
        val cause = ObdDecoder.payload(link.command("020200"), "420200", 2) ?: return null
        if (cause[0] == 0 && cause[1] == 0) return null
        val values = FREEZE_SENSORS.filter { it in supported }.mapNotNull { s ->
            ObdDecoder.payload(link.command("02${s.pid}00"), "42${s.pid}00", s.byteCount)?.let { s to s.decode(it) }
        }.toMap()
        return FreezeFrame(DtcDecoder.code(cause[0], cause[1]), values)
    }

    /** Clears codes on every module. True only if the vehicle confirmed it. */
    suspend fun clearCodes(): Boolean = lock.withLock {
        try {
            if (directEcu) link.command("ATSH$ALL_MODULES")
            ObdDecoder.messages(link.command("04")).any { it.startsWith("44") }
        } finally {
            if (directEcu) link.command("ATSH$ENGINE")
        }
    }

    private companion object {
        const val ENGINE = "7E0"
        const val TRANSMISSION = "7E1"
        const val ALL_MODULES = "7DF"
        const val MAX_BATCH_FAILURES = 3
        const val MAX_CUSTOM_FAILURES = 5
        val FREEZE_SENSORS = listOf(
            Sensor.RPM, Sensor.SPEED, Sensor.LOAD, Sensor.COOLANT, Sensor.THROTTLE,
            Sensor.STFT, Sensor.LTFT, Sensor.MAF, Sensor.INTAKE_AIR
        )
    }
}

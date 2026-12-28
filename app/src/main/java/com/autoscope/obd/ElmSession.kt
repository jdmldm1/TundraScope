package com.autoscope.obd

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** One request/reply exchange with an ELM327 adapter. Replies keep their line breaks. */
interface ObdTransport {
    suspend fun command(cmd: String): String
}

/** One request in the slow rotation and the sensors it fills. */
private class SlowJob(
    val sensors: List<Sensor>,
    val bodyModule: Boolean = false,
    val run: suspend (MutableMap<Sensor, Float>, MutableMap<String, Float>) -> Unit
)

private class SetupRefused(command: String) : IOException("This adapter doesn't support $command")

class Readings(val sensors: Map<Sensor, Float>, val custom: Map<String, Float>)

/**
 * The conversation with the vehicle: setup, sensor discovery, polling and diagnostics.
 * Used for both the real adapter and the demo simulator, so they can't behave differently.
 */
class ElmSession(
    private val link: ObdTransport,
    private val customPids: () -> List<CustomPid>,
    /** Sensors on the page being looked at. The [ModuleRequest] ones are only read while they're in here. */
    private val watching: () -> Set<Sensor> = { emptySet() }
) {
    private val lock = Mutex()
    private var isCan = false
    private var directEcu = false
    private var canBatch = false
    private var batchFailures = 0
    private var round = 0
    private var watchedTurn = 0
    private var otherTurn = 0
    private var bodyTurn = 0
    private var pageTurn = 0
    private var referenceTorque: Float? = null

    private val customWorked = mutableSetOf<String>()
    private val customFailures = mutableMapOf<String, Int>()

    private val moduleWorked = mutableSetOf<ModuleRequest>()
    private val moduleFailures = mutableMapOf<ModuleRequest, Int>()

    private var supported: Set<Sensor> = emptySet()

    /** Everything this vehicle can fill in, leaving out requests it never answered. */
    val available: Set<Sensor> get() = supported + Sensor.BATTERY + activeCustomPids().mapNotNull { it.target } +
        (if (directEcu) activeModuleRequests().flatMap { it.sensors } else emptyList())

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
        for (base in 0x00..0xA0 step 0x20) {
            if (base != 0 && String.format("%02X", base) !in pids) break
            pids += ObdDecoder.supportedPids(link.command(String.format("01%02X", base)), base)
        }
        // Torque comes as a percentage of this figure, which is fixed for the engine.
        referenceTorque = if ("63" !in pids) null
        else ObdDecoder.payload(link.command("0163"), "4163", 2)?.let { (it[0] * 256 + it[1]) * 0.737562f }
        supported = Sensor.values().filter { it.pid in pids && (it != Sensor.TORQUE || referenceTorque != null) }.toSet()
    }

    /** One polling round: the fast sensors, plus one slower item in rotation. */
    suspend fun poll(launching: Boolean = false): Readings = lock.withLock {
        val sensors = readSensors(Sensor.FAST.filter { it in supported }).toMutableMap()
        val custom = mutableMapOf<String, Float>()

        // While the engine is off, watch the battery every round so the dip during cranking is caught.
        val engineOff = sensors[Sensor.RPM] == 0f
        if (engineOff) readBattery()?.let { sensors[Sensor.BATTERY] = it }

        nextSlowJob(launching)?.run?.invoke(sensors, custom)
        Readings(sensors, custom)
    }

    private fun nextSlowJob(launching: Boolean): SlowJob? {
        val (body, engine) = slowJobs().partition { it.bodyModule }
        val (watched, others) = engine.partition { job -> job.sensors.any { it in Sensor.WATCHED } }
        fun List<SlowJob>.turn(n: Int) = if (isEmpty()) null else this[n % size]
        round++
        return when {
            // Timing a launch needs quick speed readings, but the overheat warnings can't wait for it to end.
            launching -> if (round % 4 == 0) watched.turn(watchedTurn++) else null
            round % 2 == 0 -> watched.turn(watchedTurn++)
            // Reaching another module takes many commands, which holds up the speed and RPM.
            round % BODY_EVERY == BODY_EVERY / 2 -> body.turn(bodyTurn++)
            // Shares its slot with the line above, so there's only one such visit per cycle of the watched sensors.
            round % 6 == 3 -> pageJobs().turn(pageTurn++) ?: others.turn(otherTurn++)
            else -> others.turn(otherTurn++)
        }
    }

    private fun slowJobs(): List<SlowJob> {
        val standard = Sensor.SLOW.filter { it in supported }.chunked(6).map { group ->
            SlowJob(group) { sensors, _ -> sensors += readSensors(group) }
        }
        val battery = SlowJob(listOf(Sensor.BATTERY)) { sensors, _ -> readBattery()?.let { sensors[Sensor.BATTERY] = it } }
        val custom = activeCustomPids()
            .groupBy { listOf(it.header, it.request, it.before, it.after) }
            .values
            .map { group -> SlowJob(group.mapNotNull { it.target }, group.first().isBodyModule) { sensors, values -> readCustom(group, sensors, values) } }
        return standard + battery + custom
    }

    /** Short visits to the modules the open page needs, so they never hold up the overheat warnings for long. */
    private fun pageJobs(): List<SlowJob> {
        if (!directEcu) return emptyList()
        val wanted = watching()
        return activeModuleRequests().filter { r -> r.sensors.any { it in wanted } }
            .groupBy { it.module }
            .flatMap { (module, all) -> all.chunked(REQUESTS_PER_VISIT).map { module to it } }
            .map { (module, requests) ->
                SlowJob(requests.flatMap { it.sensors }, bodyModule = true) { sensors, _ -> readModule(module, requests, sensors) }
            }
    }

    private suspend fun readModule(module: VehicleModule, requests: List<ModuleRequest>, sensors: MutableMap<Sensor, Float>) {
        // Only the ones behind an extra address send replies long enough to need the full setup.
        val shared = module.sub.isNotEmpty()
        val replies = try {
            at(module.header, if (shared) module.setup else "", if (shared) module.teardown else "") {
                requests.map { it to it.decode(link.command(it.request)) }
            }
        } catch (_: SetupRefused) {
            requests.map { it to null }
        }
        for ((request, values) in replies) {
            if (values == null) {
                moduleFailures[request] = (moduleFailures[request] ?: 0) + 1
            } else {
                moduleWorked += request
                sensors += values.filterValues { !it.isNaN() }
            }
        }
    }

    private fun activeModuleRequests() = ModuleRequest.ALL.filter { it in moduleWorked || (moduleFailures[it] ?: 0) < MAX_CUSTOM_FAILURES }

    private fun activeCustomPids() =
        customPids().filter { it.enabled && (it.id in customWorked || (customFailures[it.key()] ?: 0) < MAX_CUSTOM_FAILURES) }

    /** Editing a request gives it a fresh set of attempts. */
    private fun CustomPid.key() = "$header/$request/$before/$formula"

    private suspend fun readSensors(sensors: List<Sensor>): Map<Sensor, Float> {
        if (sensors.isEmpty()) return emptyMap()
        if (canBatch && sensors.size > 1) {
            val result = ObdDecoder.decodeBatch(link.command("01" + sensors.joinToString("") { it.pid!! }), sensors)
            if (result.isNotEmpty()) {
                batchFailures = 0
                return result.withTorque()
            }
            // Some cheap adapters can't combine requests, so go back to one at a time.
            if (++batchFailures >= MAX_BATCH_FAILURES) canBatch = false
        }
        return sensors.mapNotNull { s -> ObdDecoder.decode(s, link.command("01${s.pid}"))?.let { s to it } }.toMap().withTorque()
    }

    private fun Map<Sensor, Float>.withTorque(): Map<Sensor, Float> {
        val fraction = this[Sensor.TORQUE] ?: return this
        return this + (Sensor.TORQUE to fraction * (referenceTorque ?: Float.NaN))
    }

    private suspend fun readBattery(): Float? =
        link.command("ATRV").replace(Regex("[^0-9.]"), "").toFloatOrNull()?.takeIf { it in 3f..20f }

    private suspend fun readCustom(group: List<CustomPid>, sensors: MutableMap<Sensor, Float>, custom: MutableMap<String, Float>) {
        val response = requestCustom(group.first())
        for (pid in group) {
            val value = pid.evaluate(response)
            if (value == null) {
                customFailures[pid.key()] = (customFailures[pid.key()] ?: 0) + 1
                continue
            }
            customWorked += pid.id
            // A good reply can still mean "no reading yet": tire sensors sleep until the wheels turn.
            val converted = pid.targetValue(value) ?: continue
            custom[pid.id] = value
            pid.target?.let { sensors[it] = converted }
        }
    }

    private suspend fun requestCustom(pid: CustomPid): String {
        if (!directEcu) return ""
        return try {
            at(pid.header, pid.before, pid.after) { link.command(pid.request) }
        } catch (e: SetupRefused) {
            e.message!!
        }
    }

    /**
     * Points the adapter at one module, runs [block], then points it back at the engine. Can't be
     * cancelled partway, because an adapter left on another module would blank every gauge.
     */
    private suspend fun <T> at(header: String, before: String, after: String, block: suspend () -> T): T = withContext(NonCancellable) {
        val otherEcu = header != ENGINE
        val bodyModule = CustomPid.isBodyModule(header)
        val setup = mutableListOf<String>()
        if (otherEcu) setup += "ATSH$header"
        // Adapters only listen for engine and transmission replies (7E8-7EF) unless told otherwise.
        if (bodyModule) setup += String.format("ATCRA%03X", header.toInt(16) + 8)
        setup += CustomPid.commands(before)
        try {
            for (c in setup) {
                // Without its setup the request could reach the wrong module, so don't send it.
                if ("OK" !in link.command(c).uppercase()) throw SetupRefused(c)
            }
            block()
        } finally {
            for (c in CustomPid.commands(after)) link.command(c)
            if (bodyModule) link.command("ATAR")
            if (otherEcu) link.command("ATSH$ENGINE")
        }
    }

    /** Runs a custom request once and returns the raw reply, for checking a formula in the app. */
    suspend fun test(pid: CustomPid): String = lock.withLock { requestCustom(pid) }

    /**
     * Asks every module for its codes: the known ones, then any others that answer. Only sends requests
     * that read. Gauges pause meanwhile, so with [parkedOnly] it stops as soon as the truck moves.
     */
    suspend fun scanModules(parkedOnly: Boolean, onProgress: (String) -> Unit): ModuleScan = lock.withLock {
        if (!directEcu) throw IOException("This vehicle's network can't be scanned for other systems")
        val results = mutableListOf<ModuleResult>()
        var stopped: String? = null

        suspend fun mayContinue(): Boolean {
            currentCoroutineContext().ensureActive() // the page was closed
            if (parkedOnly) {
                val speed = ObdDecoder.decode(Sensor.SPEED, link.command("010D"))
                if (speed == null) stopped = "couldn't confirm the truck is still parked"
                else if (speed > 0f) stopped = "the truck started moving"
            }
            return stopped == null
        }

        suspend fun read(module: VehicleModule) = ModuleResult(module, try {
            at(module.header, module.setup, module.teardown) { ModuleResult.REQUESTS.map { it to askPatiently(it) } }
        } catch (e: SetupRefused) {
            listOf("setup" to e.message!!)
        })

        try {
            // Other modules can be slower than the engine, which is what the adapter has tuned its wait to.
            link.command("ATAT0")
            for (module in VehicleModule.KNOWN) {
                if (!mayContinue()) break
                onProgress("Reading ${module.name.lowercase()}...")
                results += read(module)
            }
            for ((i, module) in VehicleModule.UNKNOWN.withIndex()) {
                if (stopped != null || (i % 8 == 0 && !mayContinue())) break
                currentCoroutineContext().ensureActive()
                onProgress("Looking for other systems... ${i * 100 / VehicleModule.UNKNOWN.size}%")
                val probe = at(module.header, "", "") { link.command(PROBE) }
                if (ObdDecoder.messages(probe).isNotEmpty()) results += read(module)
            }
        } finally {
            withContext(NonCancellable) { link.command("ATAT1") }
        }
        ModuleScan(results.filter { it.answered || it.module.expected }, stopped, demo = !parkedOnly, timeMs = System.currentTimeMillis())
    }

    /** Asks again while the module only says "please wait", which would otherwise hide its real answer. */
    private suspend fun askPatiently(request: String): String {
        var reply = link.command(request)
        repeat(MAX_WAITS) {
            val messages = ObdDecoder.messages(reply)
            if (messages.isEmpty() || !messages.all { it == "7F${request.take(2)}78" }) return reply
            delay(300)
            reply = link.command(request)
        }
        return reply
    }

    /** Engine and transmission only. */
    suspend fun readDiagnostics(): DiagnosticReport = uninterrupted {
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

    /** Finishes even if the page that asked is closed, so the adapter is never left on another module. */
    private suspend fun <T> uninterrupted(block: suspend () -> T): T = lock.withLock { withContext(NonCancellable) { block() } }

    /** Clears engine and transmission codes. True only if the vehicle confirmed it. */
    suspend fun clearCodes(): Boolean = uninterrupted {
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
        const val BODY_EVERY = 30
        const val REQUESTS_PER_VISIT = 3
        const val PROBE = "1380"
        const val MAX_WAITS = 3
        val FREEZE_SENSORS = listOf(
            Sensor.RPM, Sensor.SPEED, Sensor.LOAD, Sensor.COOLANT, Sensor.THROTTLE,
            Sensor.STFT, Sensor.LTFT, Sensor.MAF, Sensor.INTAKE_AIR
        )
    }
}

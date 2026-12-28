package com.autoscope.obd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

/** Where finished and in-progress trips go. Kept abstract so this class has no Android dependencies. */
interface TripSink {
    /** Inserts when the id is 0, otherwise updates. Returns the row id. */
    fun save(trip: TripSummary): Long
    fun addMiles(miles: Double)
}

/**
 * Live vehicle state. Real and demo connections both go through [runSession], so every reading
 * reaches the same alerts, peaks, timers and trip tracking.
 */
object ObdManager {

    // Settings the UI can change
    val isMetric = MutableStateFlow(false)
    val isNightMode = MutableStateFlow(false)

    var customPids: () -> List<CustomPid> = { CustomPid.DEFAULTS }
    var tripSink: TripSink? = null

    // Connection
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState
    private val _statusMessage = MutableStateFlow("Ready to connect")
    val statusMessage: StateFlow<String> = _statusMessage
    private val _isDemo = MutableStateFlow(false)
    val isDemo: StateFlow<Boolean> = _isDemo

    /** Sensors this vehicle provides, or null when nothing is connected. */
    private val _available = MutableStateFlow<Set<Sensor>?>(null)
    val available: StateFlow<Set<Sensor>?> = _available

    // Readings. NaN means no data.
    private val values = Sensor.values().associateWith { MutableStateFlow(Float.NaN) }
    private val peaks = Sensor.values().associateWith { MutableStateFlow(Float.NaN) }
    private val _customValues = MutableStateFlow<Map<String, Float>>(emptyMap())
    val customValues: StateFlow<Map<String, Float>> = _customValues
    private val _currentGear = MutableStateFlow(Units.NO_DATA)
    val currentGear: StateFlow<String> = _currentGear

    fun flow(sensor: Sensor): StateFlow<Float> = values.getValue(sensor)
    fun peakFlow(sensor: Sensor): StateFlow<Float> = peaks.getValue(sensor)
    operator fun get(sensor: Sensor): Float = values.getValue(sensor).value
    fun peak(sensor: Sensor): Float = peaks.getValue(sensor).value

    /** One entry per open page. */
    private val watched = java.util.concurrent.CopyOnWriteArrayList<Set<Sensor>>()

    /** Reads [sensors] often for as long as the calling coroutine runs. Those from other modules aren't read otherwise. */
    suspend fun watch(sensors: Set<Sensor>): Nothing {
        watched += sensors
        try { awaitCancellation() } finally { watched -= sensors }
    }

    // Alerts
    private val alerts = AlertEngine()
    private val _alert = MutableStateFlow<Alert?>(null)
    val alert: StateFlow<Alert?> = _alert
    private val _panRise = MutableStateFlow(Float.NaN)
    val panRise: StateFlow<Float> = _panRise

    // 0-60
    private var launchTimer = LaunchTimer()
    private val _launchState = MutableStateFlow("Armed")
    val launchState: StateFlow<String> = _launchState
    private val _launchTime = MutableStateFlow(0f)
    val launchTime: StateFlow<Float> = _launchTime
    private val _bestLaunch = MutableStateFlow<Float?>(null)
    val bestLaunch: StateFlow<Float?> = _bestLaunch

    // Trips
    private var trip: TripAccumulator? = null
    private var tripId = 0L
    private var tripIsDemo = false
    private var tow: TripAccumulator? = null
    private var lastReadingMs = 0L
    private var lastSaveMs = 0L
    private var engineOffSinceMs = 0L
    private val _currentTrip = MutableStateFlow<TripSummary?>(null)
    val currentTrip: StateFlow<TripSummary?> = _currentTrip
    private val _liveMpg = MutableStateFlow(Float.NaN)
    val liveMpg: StateFlow<Float> = _liveMpg
    private val _towMode = MutableStateFlow(false)
    val towMode: StateFlow<Boolean> = _towMode
    private val _currentTow = MutableStateFlow<TripSummary?>(null)
    /** The tow in progress, or the last finished one. */
    val currentTow: StateFlow<TripSummary?> = _currentTow

    // Logging
    var logger: ((Long) -> Unit)? = null

    private val lastUpdate = mutableMapOf<Sensor, Long>()
    @Volatile private var session: ElmSession? = null
    private var demoJob: Job? = null
    private var lastSessionDemo: Boolean? = null
    private val sessionLock = Mutex()
    val isDemoActive: Boolean get() = demoJob?.isActive == true

    /**
     * Opens the vehicle and polls until the link fails or the coroutine is cancelled.
     * Always leaves the state disconnected with readings blanked.
     */
    suspend fun runSession(
        link: ObdTransport,
        name: String,
        demo: Boolean,
        clock: () -> Long = System::currentTimeMillis,
        pauseMs: Long = 20
    ) = sessionLock.withLock {
        _isDemo.value = demo
        _connectionState.value = ConnectionState.CONNECTING
        _statusMessage.value = "Connecting to $name..."
        val s = ElmSession(link, { customPids() }, { watched.flatten().toSet() })
        try {
            s.open()
            session = s
            startSession(demo)
            _connectionState.value = ConnectionState.CONNECTED
            _statusMessage.value = if (demo) "Demo mode (simulated Tundra)" else "Connected to $name"
            while (true) {
                _available.value = s.available
                onReadings(clock(), s.poll(launching = launchTimer.isTiming), demo)
                delay(pauseMs)
            }
        } finally {
            session = null
            blankReadings()
            _connectionState.value = ConnectionState.DISCONNECTED
            _isDemo.value = false
        }
    }

    fun setStatus(state: ConnectionState, message: String) {
        _connectionState.value = state
        _statusMessage.value = message
    }

    @Synchronized
    private fun startSession(demo: Boolean) {
        alerts.reset()
        // Demo peaks, launch times and tows must never pass for the truck's own.
        if (lastSessionDemo != demo) {
            finishTrip()
            _currentTrip.value = null
            _currentTow.value = null
            peaks.values.forEach { it.value = Float.NaN }
            launchTimer = LaunchTimer()
        }
        lastSessionDemo = demo
    }

    @Synchronized
    private fun onReadings(nowMs: Long, readings: Readings, demo: Boolean) {
        for ((sensor, value) in readings.sensors) {
            values.getValue(sensor).value = value
            lastUpdate[sensor] = nowMs
            val peak = peaks.getValue(sensor)
            peak.value = TripAccumulator.maxKnown(peak.value, value)
        }
        // A sensor that stops answering must not keep showing its last good value.
        for ((sensor, at) in lastUpdate.toMap()) {
            if (nowMs - at > sensor.staleMs) {
                values.getValue(sensor).value = Float.NaN
                lastUpdate -= sensor
            }
        }
        if (readings.custom.isNotEmpty()) _customValues.value = _customValues.value + readings.custom

        val mph = this[Sensor.SPEED]
        _currentGear.value = ObdDecoder.gearText(this[Sensor.GEAR], mph)
        _alert.value = alerts.evaluate(
            nowMs, this[Sensor.TRANS_PAN], this[Sensor.TRANS_CONVERTER], this[Sensor.COOLANT], _towMode.value, isMetric.value
        )
        _panRise.value = alerts.panRisePerMinute

        launchTimer.update(nowMs, mph)
        _launchState.value = launchTimer.state
        _launchTime.value = launchTimer.elapsed
        _bestLaunch.value = launchTimer.best

        trackTrip(nowMs, demo)
        logger?.invoke(nowMs)
    }

    private fun trackTrip(nowMs: Long, demo: Boolean) {
        val rpm = this[Sensor.RPM]
        if (rpm > 0f) engineOffSinceMs = 0L else if (rpm == 0f && engineOffSinceMs == 0L) engineOffSinceMs = nowMs

        val gap = lastReadingMs != 0L && nowMs - lastReadingMs > NEW_TRIP_GAP_MS
        val parked = engineOffSinceMs != 0L && nowMs - engineOffSinceMs > PARKED_MS
        if (trip != null && (gap || tripIsDemo != demo || (parked && trip!!.miles > 0))) finishTrip()
        lastReadingMs = nowMs

        val current = trip ?: TripAccumulator(nowMs).also {
            trip = it
            tripId = 0
            tripIsDemo = demo
            it.towed = _towMode.value
            lastSaveMs = nowMs
        }
        if (_towMode.value && tow == null) tow = TripAccumulator(nowMs, isTowLog = true)

        val sample = TripAccumulator.Sample(
            this[Sensor.SPEED], rpm, this[Sensor.MAF], this[Sensor.TRANS_PAN], this[Sensor.TRANS_CONVERTER],
            this[Sensor.COOLANT], this[Sensor.LTFT], this[Sensor.BATTERY], _panRise.value
        )
        val miles = current.add(nowMs, sample)
        tow?.add(nowMs, sample)
        if (!demo && miles > 0) tripSink?.addMiles(miles)

        _liveMpg.value = TripAccumulator.liveMpg(sample.mph, sample.maf)
        _currentTrip.value = current.summary(tripId)
        tow?.let { _currentTow.value = it.summary() }
        if (nowMs - lastSaveMs > SAVE_EVERY_MS) saveTrip(nowMs)
    }

    /** Saved as it goes, so a drive isn't lost if Android stops the app. */
    private fun saveTrip(nowMs: Long) {
        lastSaveMs = nowMs
        val t = trip ?: return
        if (tripIsDemo || t.miles < MIN_TRIP_MILES) return
        tripId = tripSink?.save(t.summary(tripId)) ?: 0L
    }

    @Synchronized
    fun finishTrip() {
        finishTow()
        saveTrip(lastReadingMs)
        trip = null
        tripId = 0
        engineOffSinceMs = 0
    }

    private fun finishTow() {
        val t = tow ?: return
        val summary = t.summary()
        _currentTow.value = summary
        if (!tripIsDemo && t.miles >= MIN_TRIP_MILES) tripSink?.save(summary)
        tow = null
    }

    @Synchronized
    fun setTowMode(on: Boolean) {
        if (_towMode.value == on) return
        _towMode.value = on
        if (on) {
            _currentTow.value = null
            trip?.towed = true
        } else {
            finishTow()
        }
    }

    @Synchronized
    fun dismissAlert(nowMs: Long = System.currentTimeMillis()) {
        _alert.value?.let { alerts.dismiss(it.id, nowMs) }
        _alert.value = null
    }

    @Synchronized
    fun resetPeaks() {
        for (s in Sensor.values()) peaks.getValue(s).value = values.getValue(s).value
    }

    @Synchronized
    private fun blankReadings() {
        values.values.forEach { it.value = Float.NaN }
        lastUpdate.clear()
        _customValues.value = emptyMap()
        _available.value = null
        _currentGear.value = Units.NO_DATA
        _liveMpg.value = Float.NaN
        _panRise.value = Float.NaN
        _alert.value = null
    }

    private fun requireSession() = session ?: throw IOException("Connect to the vehicle first")

    suspend fun readDiagnostics(): DiagnosticReport = requireSession().readDiagnostics()

    /** The last scan of the other systems, kept so it's still there after leaving the page. */
    var lastModuleScan: ModuleScan? = null
        private set

    suspend fun scanModules(onProgress: (String) -> Unit): ModuleScan {
        val s = requireSession()
        val demo = _isDemo.value
        if (!demo && this[Sensor.SPEED] != 0f) throw IOException("Park first. Gauges and warnings pause during this scan.")
        return s.scanModules(parkedOnly = !demo, onProgress).also { lastModuleScan = it }
    }

    suspend fun clearCodes(): Boolean {
        val s = requireSession()
        if (!_isDemo.value && this[Sensor.RPM] > 0f) throw IOException("Turn the engine off (ignition on) before clearing codes")
        return s.clearCodes()
    }

    suspend fun testCustomPid(pid: CustomPid): String = requireSession().test(pid)

    @Synchronized
    fun startDemoMode() {
        if (isDemoActive) return
        demoJob = CoroutineScope(Dispatchers.Default).launch {
            runSession(SimulatedTundra(), "demo", demo = true, pauseMs = 60)
        }
    }

    fun stopDemoMode() {
        demoJob?.cancel()
        demoJob = null
    }

    private const val NEW_TRIP_GAP_MS = 5 * 60_000L
    private const val PARKED_MS = 3 * 60_000L
    private const val SAVE_EVERY_MS = 30_000L
    private const val MIN_TRIP_MILES = 0.1
}

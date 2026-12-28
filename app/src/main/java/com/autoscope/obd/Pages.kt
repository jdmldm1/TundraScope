package com.autoscope.obd

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Environment
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

enum class Page(val title: String, val layout: Int) {
    DASHBOARD("DASHBOARD", R.layout.page_speedo),
    INTAKE("INTAKE", R.layout.page_engine_front),
    AIR_FLOW("AIR FLOW", R.layout.page_chassis_top),
    TRANSMISSION("TRANSMISSION & LOAD", R.layout.page_truck_side),
    TIRES("TIRE PRESSURE", R.layout.page_chassis_4_wheels),
    POWERTRAIN("POWERTRAIN AND FUEL", R.layout.page_engine_block),
    REAR("REAR AXLE & EXHAUST", R.layout.page_rear_axle),
    FRONT("FRONT SUSPENSION", R.layout.page_front_suspension),
    MANIFOLD("INTAKE & MANIFOLD", R.layout.page_intake_top),
    ANALYSIS("HEALTH ANALYSIS", R.layout.page_ai_summary),
    GRAPH("LIVE TELEMETRY GRAPH", R.layout.page_graph),
    TRIP("TRIP COMPUTER", R.layout.page_trip),
    SETTINGS("SYSTEM CONFIGURATION", R.layout.page_settings),
    GARAGE("DIGITAL GARAGE", R.layout.page_digital_garage),
    ADVANCED("ADVANCED DIAGNOSTICS", R.layout.page_advanced_diag),
    VITALS("ENGINE VITALS", R.layout.page_engine_vitals),
    SENSORS("ALL SENSORS", R.layout.page_panel),
    TOW("TOW MODE", R.layout.page_panel),
    CODES("TROUBLE CODES", R.layout.page_panel),
    HISTORY("TRIP HISTORY", R.layout.page_panel),
    CUSTOM("CUSTOM SENSORS", R.layout.page_panel),
    INCLINE("PITCH & ROLL", R.layout.page_panel)
}

/** [min] and [max] are in the sensor's stored (imperial) units. */
data class GaugeInfo(
    val title: String, val sensor: Sensor, val min: Float, val max: Float, val colorHex: String, val showPeak: Boolean = false
) {
    fun draw(value: Float, metric: Boolean, scale: Float = 1f): Bitmap = GaugeRenderer.drawCircularGauge(
        value = value, min = min, max = max,
        unit = Units.label(sensor.quantity, metric),
        displayValue = Units.number(sensor.quantity, value, metric),
        label = title,
        accentColor = Color.parseColor(colorHex),
        peakValue = if (showPeak) ObdManager.peak(sensor) else null,
        scale = scale
    )
}

/** Fills in one page. Everything it starts lives in the given scope, so it stops with the page. */
class PageBinder(private val activity: MainActivity) {
    private lateinit var view: View
    private lateinit var scope: CoroutineScope
    private val metric = ObdManager.isMetric

    fun bind(view: View, page: Page, scope: CoroutineScope) {
        this.view = view
        this.scope = scope
        view.findViewById<TextView>(R.id.tvPageTitle)?.text = page.title
        bindHud()
        when (page) {
            Page.DASHBOARD -> dashboard()
            Page.INTAKE -> {
                gauge(R.id.gaugeTL, COOLANT)
                gauge(R.id.gaugeTR, GaugeInfo("Ambient", Sensor.AMBIENT, 0f, 150f, "#FFC107"))
                gauge(R.id.gaugeBL, INTAKE_AIR)
                gauge(R.id.gaugeBR, OIL)
            }
            Page.AIR_FLOW -> {
                gauge(R.id.gaugeTL, INTAKE_AIR)
                gauge(R.id.gaugeTR, THROTTLE)
                gauge(R.id.gaugeBL, MASS_AIR)
                gauge(R.id.gaugeBR, GaugeInfo("Pedal", Sensor.ACCELERATOR, 0f, 100f, "#00BCD4"))
            }
            Page.TRANSMISSION -> {
                gauge(R.id.gauge1, PAN)
                gauge(R.id.gauge2, CONVERTER)
                gauge(R.id.gauge3, GaugeInfo("Load", Sensor.LOAD, 0f, 100f, "#4CAF50"))
                gauge(R.id.gauge4, GaugeInfo("Turbine", Sensor.TURBINE, 0f, 8000f, "#FF5252"))
            }
            Page.TIRES -> {
                gauge(R.id.gaugeFL, GaugeInfo("Tire FL", Sensor.TIRE_FL, 0f, 50f, "#FF9800"))
                gauge(R.id.gaugeFR, GaugeInfo("Tire FR", Sensor.TIRE_FR, 0f, 50f, "#FF9800"))
                gauge(R.id.gaugeRL, GaugeInfo("Tire RL", Sensor.TIRE_RL, 0f, 50f, "#FF9800"))
                gauge(R.id.gaugeRR, GaugeInfo("Tire RR", Sensor.TIRE_RR, 0f, 50f, "#FF9800"))
                // Say why rather than showing an empty page.
                ObdManager.available.show { available ->
                    if (available != null && Sensor.TIRE_FL !in available) {
                        view.findViewById<TextView>(R.id.tvPageTitle).text = "TIRE PRESSURE - NO REPLY, SEE CUSTOM SENSORS"
                    }
                }
            }
            Page.POWERTRAIN -> {
                gauge(R.id.gaugeL1, INTAKE_AIR)
                gauge(R.id.gaugeL2, THROTTLE)
                gauge(R.id.gaugeL3, MASS_AIR)
                gauge(R.id.gaugeM1, COOLANT)
                gauge(R.id.gaugeM2, GaugeInfo("AF Target", Sensor.AIR_FUEL, 10f, 20f, "#4CAF50"))
                gauge(R.id.gaugeR1, GaugeInfo("Air Fuel B1", Sensor.AIR_FUEL_B1, 10f, 20f, "#00BCD4"))
                gauge(R.id.gaugeR2, GaugeInfo("Air Fuel B2", Sensor.AIR_FUEL_B2, 10f, 20f, "#00BCD4"))
                gauge(R.id.gaugeR3, CATALYST)
            }
            // The Tundra has no differential or brake sensors on OBD, so these pages show real ones.
            Page.REAR -> {
                gauge(R.id.gaugeTL, PAN)
                gauge(R.id.gaugeTR, GaugeInfo("Fuel Level", Sensor.FUEL_LEVEL, 0f, 100f, "#FFC107"))
                gauge(R.id.gaugeBL, GaugeInfo("Cat Temp B2", Sensor.CATALYST_B2, 500f, 1800f, "#FF4081", true))
                gauge(R.id.gaugeBR, CATALYST)
            }
            Page.FRONT -> {
                gauge(R.id.gaugeTL, CONVERTER)
                gauge(R.id.gaugeTR, PAN)
                gauge(R.id.gaugeBL, COOLANT)
                gauge(R.id.gaugeBR, OIL)
            }
            Page.MANIFOLD -> {
                gauge(R.id.gaugeTL, INTAKE_AIR)
                gauge(R.id.gaugeTR, THROTTLE)
                gauge(R.id.gaugeBL, MASS_AIR)
                gauge(R.id.gaugeBR, GaugeInfo("Torque", Sensor.TORQUE, 0f, 450f, "#FF9800", true))
            }
            Page.ANALYSIS -> analysis()
            Page.GRAPH -> {
                val graph = view.findViewById<TelemetryGraphView>(R.id.graphView)
                combine(ObdManager.flow(Sensor.SPEED), ObdManager.flow(Sensor.RPM)) { s, r -> s to r }.show { (speed, rpm) ->
                    if (!speed.isNaN() && !rpm.isNaN()) graph.addData(rpm, speed)
                }
            }
            Page.TRIP -> trip()
            Page.SETTINGS -> settings()
            Page.GARAGE -> garage()
            Page.ADVANCED -> {
                text(R.id.tvStft, Sensor.STFT, Sensor.STFT_B2)
                text(R.id.tvLtft, Sensor.LTFT, Sensor.LTFT_B2)
                text(R.id.tvAfr, Sensor.AIR_FUEL)
                text(R.id.tvThrottle, Sensor.THROTTLE)
                text(R.id.tvTorque, Sensor.TORQUE)
                text(R.id.tvBaro, Sensor.BAROMETER)
            }
            Page.VITALS -> {
                text(R.id.tvOilTemp, Sensor.OIL)
                text(R.id.tvFuelRate, Sensor.FUEL_RATE)
                text(R.id.tvTiming, Sensor.TIMING)
                text(R.id.tvRunTime, Sensor.RUN_TIME)
                text(R.id.tvO2B1, Sensor.O2_REAR_B1)
                text(R.id.tvO2B2, Sensor.O2_REAR_B2)
            }
            Page.SENSORS -> allSensors()
            Page.TOW -> tow()
            Page.CODES -> codes()
            Page.HISTORY -> history()
            Page.CUSTOM -> customSensors()
            Page.INCLINE -> incline()
        }
    }

    private fun <T> Flow<T>.show(block: (T) -> Unit) {
        scope.launch { collect { block(it) } }
    }

    private fun gauge(id: Int, info: GaugeInfo) {
        val image = view.findViewById<ImageView>(id) ?: return
        image.setOnClickListener { activity.showExpandedGauge(info) }
        combine(ObdManager.flow(info.sensor), metric) { v, m -> info.draw(v, m) }.show { image.setImageBitmap(it) }
        // Hide gauges this truck can't fill, but leave them visible until that's known.
        ObdManager.available.show { image.visibility = if (it == null || info.sensor in it) View.VISIBLE else View.INVISIBLE }
    }

    private fun text(id: Int, vararg sensors: Sensor) {
        val target = view.findViewById<TextView>(id) ?: return
        combine(sensors.map { ObdManager.flow(it) } + metric) {
            sensors.joinToString(" / ") { s -> Units.text(s.quantity, ObdManager[s], metric.value) }
        }.show { target.text = it }
    }

    /** Everything this truck answers, refreshed twice a second. */
    private fun allSensors() {
        scope.launch {
            while (true) {
                val available = ObdManager.available.value
                panelText.text = if (available == null) "Connect to the truck to see every reading it gives."
                else (if (ObdManager.isDemo.value) "DEMO DATA - not from your truck\n\n" else "") +
                    SENSOR_GROUPS.mapNotNull { (title, sensors) ->
                        sensors.filter { it in available }.ifEmpty { null }?.joinToString("\n", "$title\n") {
                            "${it.label}: ${Units.text(it.quantity, ObdManager[it], metric.value)}"
                        }
                    }.joinToString("\n\n")
                delay(500)
            }
        }
    }

    private fun bindHud() {
        val hud = view.findViewById<TextView>(R.id.tvGlobalHud) ?: return
        combine(
            ObdManager.flow(Sensor.SPEED), ObdManager.flow(Sensor.RPM), ObdManager.isNightMode, ObdManager.accentColorHex, metric
        ) { speed, rpm, night, accent, m ->
            hud.setTextColor(Color.parseColor(if (night) "#B71C1C" else accent))
            "SPD: ${Units.number(Quantity.SPEED, speed, m)} | RPM: ${Units.number(Quantity.RPM, rpm, m)} | " +
                "GEAR: ${ObdManager.currentGear.value} | LOAD: ${Units.text(Quantity.PERCENT, ObdManager[Sensor.LOAD], m)}"
        }.show { hud.text = it }
    }

    private fun dashboard() {
        val speedo = view.findViewById<ImageView>(R.id.ivHeroSpeed)
        combine(ObdManager.flow(Sensor.SPEED), ObdManager.alert, metric) { speed, alert, m ->
            GaugeRenderer.drawHeroSpeedometer(speed, ObdManager.currentGear.value, ObdManager.peak(Sensor.SPEED), alert != null, m, 2f)
        }.show { speedo.setImageBitmap(it) }
        val tach = GaugeInfo("Engine", Sensor.RPM, 0f, 8000f, "#FF5252")
        val tachView = view.findViewById<ImageView>(R.id.ivTachometer)
        ObdManager.flow(Sensor.RPM).show { tachView.setImageBitmap(tach.draw(it, false, 2f)) }

        fun corner(id: Int, label: String, sensor: Sensor) =
            combine(ObdManager.flow(sensor), metric) { v, m -> "$label:\n${Units.text(sensor.quantity, v, m)}" }
                .show { view.findViewById<TextView>(id).text = it }
        corner(R.id.tvMetaTL, "COOLANT", Sensor.COOLANT)
        corner(R.id.tvMetaTR, "INTAKE", Sensor.INTAKE_AIR)
        corner(R.id.tvMetaBL, "BATTERY", Sensor.BATTERY)
        corner(R.id.tvMetaBR, "FUEL", Sensor.FUEL_LEVEL)
    }

    private fun analysis() {
        val log = view.findViewById<TextView>(R.id.tvAiLog)
        scope.launch {
            while (true) {
                val m = metric.value
                val history = withContext(Dispatchers.IO) { AutoScopeApp.trips(activity).recent() }
                val live = ObdManager.currentTrip.value.takeIf { ObdManager.connectionState.value == ConnectionState.CONNECTED }
                val subject = live ?: history.firstOrNull { !it.isTowLog }
                val past = history.count { !it.isTowLog && it.id != subject?.id && it.towed == subject?.towed }
                val lines = mutableListOf(if (live != null) "THIS DRIVE" else "LAST DRIVE")
                val findings = subject?.let { HealthAnalysis.analyze(it, history, m) }.orEmpty()
                lines += when {
                    subject == null -> listOf("No drives recorded yet.")
                    findings.isNotEmpty() -> findings.map { "! $it" }
                    past < HealthAnalysis.MIN_HISTORY ->
                        listOf("Learning what's normal for this truck: $past of ${HealthAnalysis.MIN_HISTORY} drives recorded.")
                    else -> listOf("Nothing unusual compared with your last $past drives.")
                }
                lines += "\nSERVICE"
                lines += MaintenanceManager.dueSoon().ifEmpty { listOf("No maintenance due.") }
                log.text = lines.joinToString("\n")
                delay(5_000)
            }
        }
    }

    private fun trip() {
        fun set(id: Int, value: String, label: String) { view.findViewById<TextView>(id).text = "$value\n$label" }
        ObdManager.liveMpg.show { set(R.id.tvLiveMpg, mpg(it), "MPG") }
        scope.launch {
            val typical = withContext(Dispatchers.IO) { HealthAnalysis.typicalMpg(AutoScopeApp.trips(activity).recent()) }
            combine(ObdManager.currentTrip, ObdManager.flow(Sensor.FUEL_LEVEL), AppSettings.tankGallons) { t, fuel, tank ->
                Triple(t, fuel, tank)
            }.collect { (t, fuel, tank) ->
                set(R.id.tvAvgMpg, mpg(t?.mpg ?: Float.NaN), "AVG")
                set(R.id.tvDistance, "%.2f".format(t?.miles ?: 0.0), "MILES")
                set(R.id.tvFuelUsed, "%.2f".format(t?.gallons ?: 0.0), "GAL USED")
                // Early in a drive the average swings wildly, so prefer recent history.
                val economy = if (!typical.isNaN()) typical else if ((t?.miles ?: 0.0) > 5) t!!.mpg else Float.NaN
                val range = HealthAnalysis.milesToEmpty(fuel, tank, economy)
                view.findViewById<TextView>(R.id.tvRange).text =
                    if (range.isNaN()) "RANGE: --" else "RANGE: ABOUT %.0f MILES (%.1f GAL TANK)".format(range, tank)
            }
        }
    }

    private fun mpg(v: Float) = if (v.isNaN()) Units.NO_DATA else "%.1f".format(v)

    private fun settings() {
        fun color(id: Int, hex: String) = view.findViewById<Button>(id).setOnClickListener { ObdManager.accentColorHex.value = hex }
        color(R.id.btnColorCyan, "#00E5FF")
        color(R.id.btnColorRed, "#FF5252")
        color(R.id.btnColorGreen, "#00E676")

        val units = view.findViewById<Button>(R.id.btnToggleUnits)
        metric.show { units.text = if (it) "UNITS: METRIC (KMH/C)" else "UNITS: IMPERIAL (MPH/F)" }
        units.setOnClickListener { AppSettings.toggleMetric() }
        val voice = view.findViewById<Button>(R.id.btnVoice)
        AppSettings.voiceAlerts.show { voice.text = if (it) "VOICE ALERTS: ON" else "VOICE ALERTS: OFF" }
        voice.setOnClickListener { AppSettings.toggleVoice() }
        val tank = view.findViewById<Button>(R.id.btnTank)
        AppSettings.tankGallons.show { tank.text = "TANK: %.1f GAL".format(it) }
        tank.setOnClickListener { AppSettings.toggleTank() }

        val log = view.findViewById<Button>(R.id.btnToggleLogging)
        val status = view.findViewById<TextView>(R.id.tvLogStatus)
        CsvLogger.isLogging.show { logging ->
            val path = CsvLogger.path.value
            log.text = if (logging) "STOP DATALOGGING" else "START CSV DATALOG"
            log.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (logging) "#4CAF50" else "#D32F2F"))
            status.text = if (logging) "Logging to: $path" else if (path.isNotEmpty()) "Saved: $path" else "Status: Inactive"
        }
        log.setOnClickListener {
            if (CsvLogger.isLogging.value) CsvLogger.stop() else try {
                CsvLogger.start(activity)
            } catch (e: IOException) {
                activity.toast("Could not start the log: ${e.message}")
            }
        }
    }

    private fun garage() {
        val odometer = view.findViewById<TextView>(R.id.tvTotalMileage)
        MaintenanceManager.totalMileage.show { odometer.text = "Odometer: %,.0f miles (tap to correct)".format(it) }
        odometer.setOnClickListener {
            val reported = ObdManager[Sensor.ODOMETER].takeIf { !it.isNaN() && !ObdManager.isDemo.value }
            val input = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText("%.0f".format(reported?.toDouble() ?: MaintenanceManager.totalMileage.value))
            }
            AlertDialog.Builder(activity).setTitle(if (reported != null) "Odometer reported by the truck" else "Odometer from the dash").setView(input)
                .setPositiveButton("Save") { _, _ -> input.text.toString().toDoubleOrNull()?.let(MaintenanceManager::setOdometer) }
                .setNegativeButton("Cancel", null).show()
        }
        fun service(textId: Int, buttonId: Int, label: String, miles: Flow<Float>, reset: () -> Unit) {
            miles.show { view.findViewById<TextView>(textId).text = "$label:\n%,.0f miles".format(it) }
            view.findViewById<Button>(buttonId).setOnClickListener {
                AlertDialog.Builder(activity).setTitle("Mark as done today?").setMessage(label.removeSuffix(" in"))
                    .setPositiveButton("Done today") { _, _ -> reset() }.setNegativeButton("Cancel", null).show()
            }
        }
        service(R.id.tvOilStatus, R.id.btnResetOil, "Oil Change in", MaintenanceManager.milesUntilOilChange, MaintenanceManager::resetOilChange)
        service(R.id.tvTireStatus, R.id.btnResetTires, "Tire Rotation in", MaintenanceManager.milesUntilTireRotation, MaintenanceManager::resetTireRotation)
        service(R.id.tvTransStatus, R.id.btnResetTrans, "Trans Fluid in", MaintenanceManager.milesUntilTransFluid, MaintenanceManager::resetTransFluid)
    }

    private val panelText: TextView get() = view.findViewById(R.id.panelText)

    private fun button(id: Int, text: String, onClick: () -> Unit): Button = view.findViewById<Button>(id).apply {
        this.text = text
        visibility = View.VISIBLE
        setOnClickListener { onClick() }
    }

    private fun tow() {
        val toggle = button(R.id.panelButton1, "") { ObdManager.setTowMode(!ObdManager.towMode.value) }
        ObdManager.towMode.show { toggle.text = if (it) "END TOW" else "START TOW" }
        // currentTrip changes with every reading, which keeps the temperatures and gear up to date.
        combine(ObdManager.towMode, ObdManager.currentTow, ObdManager.panRise, metric, ObdManager.currentTrip) { on, tow, rise, m, _ ->
            val clutch = Units.text(Quantity.LOCKUP, ObdManager[Sensor.LOCKUP], m).lowercase()
            val live = (if (ObdManager.isDemo.value) "DEMO DATA - not from your truck\n\n" else "") +
                "Trans pan: ${Units.text(Quantity.TEMPERATURE, ObdManager[Sensor.TRANS_PAN], m)}   " +
                "Converter: ${Units.text(Quantity.TEMPERATURE, ObdManager[Sensor.TRANS_CONVERTER], m)}\n" +
                "Trend: ${trend(rise, m)}   Gear: ${ObdManager.currentGear.value}   Converter clutch: $clutch"
            when {
                on -> "$live\n\n" + (tow?.let { "THIS TOW\n${towDetails(it, m)}" } ?: "Waiting for the vehicle...")
                tow != null -> "$live\n\nLAST TOW\n${towDetails(tow, m)}"
                else -> "$live\n\nTow mode warns you before the transmission overheats, based on how fast it's heating up, " +
                    "and saves a summary when you finish."
            }
        }.show { panelText.text = it }
    }

    private fun trend(rise: Float, metric: Boolean): String {
        if (rise.isNaN()) return "needs a minute of driving"
        val perMinute = if (metric) rise * 5f / 9f else rise
        val unit = Units.label(Quantity.TEMPERATURE, metric)
        return if (kotlin.math.abs(perMinute) < 0.5f) "steady" else "%+.1f%s per minute".format(perMinute, unit)
    }

    private fun towDetails(t: TripSummary, m: Boolean): String = listOf(
        "%.1f miles in %d min, %s mpg".format(t.miles, t.minutes, mpg(t.mpg)),
        "Peak pan ${Units.text(Quantity.TEMPERATURE, t.peakPan, m)}, converter ${Units.text(Quantity.TEMPERATURE, t.peakConverter, m)}, " +
            "coolant ${Units.text(Quantity.TEMPERATURE, t.peakCoolant, m)}",
        "Time over ${Units.text(Quantity.TEMPERATURE, AlertEngine.PAN_HOT, m)}: %d:%02d".format(t.hotSeconds / 60, t.hotSeconds % 60)
    ).joinToString("\n")

    private fun codes() {
        val text = panelText
        val buttons = mutableListOf<Button>()
        var job: Job? = null
        val run = { block: suspend () -> String ->
            if (job?.isActive != true) {
                buttons.forEach { it.isEnabled = false }
                text.text = "Reading..."
                job = scope.launch {
                    text.text = try {
                        withContext(Dispatchers.IO) { block() }
                    } catch (e: IOException) {
                        e.message ?: "Could not reach the vehicle"
                    } finally {
                        buttons.forEach { it.isEnabled = true }
                    }
                }
            }
        }
        fun offerToShare() {
            buttons += button(R.id.panelButton4, "SHARE") {
                val log = ObdManager.lastModuleScan?.log() ?: return@button
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "AutoScope system scan").putExtra(Intent.EXTRA_TEXT, log)
                activity.startActivity(Intent.createChooser(send, "Share the scan"))
            }
        }
        val previous = ObdManager.lastModuleScan
        text.text = if (previous != null) "LAST SCAN OF THE OTHER SYSTEMS\n\n" + demoLabel(previous.demo) + previous.summary()
        else "ENGINE checks the engine and transmission.\n\nALL SYSTEMS also asks the ABS, airbags, tire pressure, climate and any " +
            "other system it can find. It only reads, takes a minute or two, and needs the truck parked with the ignition on."
        if (previous != null) offerToShare()

        buttons += button(R.id.panelButton1, "ENGINE") {
            run { report(ObdManager.readDiagnostics()) + "\n\nABS, airbags and other systems weren't checked. Use ALL SYSTEMS for those." }
        }
        buttons += button(R.id.panelButton3, "ALL SYSTEMS") {
            run {
                val scan = ObdManager.scanModules { step -> text.post { text.text = step } }
                val saved = if (scan.demo) "" else save(scan)
                val engine = report(ObdManager.readDiagnostics())
                text.post { offerToShare() }
                "$engine\n\n${scan.summary()}$saved"
            }
        }
        buttons += button(R.id.panelButton2, "CLEAR CODES") {
            AlertDialog.Builder(activity).setTitle("Clear engine and transmission codes?")
                .setMessage("This turns off the check engine light and also erases the freeze frame and emissions readiness, " +
                    "which take several drives to come back. Scan and note the codes first. Ignition on, engine off.")
                .setPositiveButton("Clear codes") { _, _ ->
                    run {
                        if (ObdManager.clearCodes()) "Codes cleared.\n\n" + report(ObdManager.readDiagnostics())
                        else "The vehicle didn't confirm the clear. Check that the ignition is on and the engine is off."
                    }
                }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun save(scan: ModuleScan): String = try {
        val file = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "AutoScope_Scan_${scan.timeMs}.txt")
        file.writeText(scan.log())
        "\n\nSaved: ${file.absolutePath}"
    } catch (e: IOException) {
        "\n\nCouldn't save the scan: ${e.message}"
    }

    private fun demoLabel(demo: Boolean) = if (demo) "DEMO DATA - not from your truck\n\n" else ""

    private fun report(r: DiagnosticReport): String {
        val m = metric.value
        val lines = mutableListOf<String>()
        if (ObdManager.isDemo.value) lines += "DEMO DATA - not from your truck\n"
        lines += if (r.codes.isEmpty()) listOf("No engine or transmission codes.") else r.codes.map { "${it.code}  ${it.status.label}\n${it.description}\n" }
        r.freezeFrame?.let { f ->
            lines += "When ${f.code} was set:"
            lines += f.values.entries.joinToString("\n") { (s, v) -> "  ${s.label}: ${Units.text(s.quantity, v, m)}" }
        }
        r.readiness?.let { rd ->
            lines += "\nCheck engine light: ${if (rd.checkEngineLight) "ON" else "off"}"
            val waiting = rd.monitors.filter { !it.complete }.map { it.name }
            lines += if (waiting.isEmpty()) "Emissions monitors: all ready" else "Emissions monitors not ready: ${waiting.joinToString()}"
        }
        return lines.joinToString("\n")
    }

    private fun history() {
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        scope.launch {
            val trips = withContext(Dispatchers.IO) { AutoScopeApp.trips(activity).recent() }
            val m = metric.value
            panelText.text = if (trips.isEmpty()) "No drives recorded yet. Drives are saved automatically once you've gone a tenth of a mile."
            else trips.joinToString("\n\n") { t ->
                "${format.format(Date(t.startMs))}  ${if (t.isTowLog) "TOW" else if (t.towed) "DRIVE (towing)" else "DRIVE"}\n${towDetails(t, m)}"
            }
        }
    }

    private fun incline() {
        val image = view.findViewById<ImageView>(R.id.panelImage).apply { visibility = View.VISIBLE }
        if (activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
            // Side by side only suits landscape.
            val body = image.parent as LinearLayout
            body.orientation = LinearLayout.VERTICAL
            for (i in 0 until body.childCount) body.getChildAt(i).layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, if (i == 0) 3f else 1f)
        }
        button(R.id.panelButton1, "SET LEVEL") { Attitude.setLevel() }
        Attitude.isLevelSet.show { set ->
            panelText.text = if (set) "Relative to where you set level. Tap SET LEVEL again if you move the phone."
            else "Mount the phone upright facing you, park on level ground, then tap SET LEVEL."
        }
        Attitude.tilt.show { image.setImageBitmap(GaugeRenderer.drawInclinometer(it.pitch, it.roll)) }
        scope.launch {
            Attitude.acquire(activity)
            try { kotlinx.coroutines.awaitCancellation() } finally { Attitude.release(activity) }
        }
    }

    private fun customSensors() {
        panelText.text = "Tap a sensor to edit its request or formula. Only read requests are allowed."
        val list = view.findViewById<LinearLayout>(R.id.panelList)
        button(R.id.panelButton1, "ADD SENSOR") {
            edit(CustomPid("custom_${System.currentTimeMillis()}", "", "7E0", "", "A", FormulaUnit.OTHER))
        }
        button(R.id.panelButton2, "RESTORE DEFAULTS") {
            AlertDialog.Builder(activity).setTitle("Restore the built-in sensors?")
                .setMessage("Your changes to the built-in sensors are undone. Sensors you added are kept.")
                .setPositiveButton("Restore") { _, _ -> AppSettings.restoreDefaultPids() }.setNegativeButton("Cancel", null).show()
        }
        AppSettings.customPids.show { pids ->
            list.removeAllViews()
            for (pid in pids) list.addView(TextView(activity).apply {
                textSize = 16f
                setTextColor(if (pid.enabled) Color.WHITE else Color.GRAY)
                setPadding(0, 24, 0, 24)
                setOnClickListener { edit(pid) }
                ObdManager.customValues.map { it[pid.id] }.show { v ->
                    text = "${pid.name}: ${if (!pid.enabled) "off" else v?.let(pid::display) ?: Units.NO_DATA}\n${pid.header} ${pid.request}   ${pid.formula}"
                }
            })
        }
    }

    private fun edit(pid: CustomPid) {
        val form = activity.layoutInflater.inflate(R.layout.dialog_custom_pid, null)
        fun field(id: Int, value: String) = form.findViewById<EditText>(id).apply { setText(value) }
        val name = field(R.id.etName, pid.name)
        val header = field(R.id.etHeader, pid.header)
        val request = field(R.id.etRequest, pid.request)
        val formula = field(R.id.etFormula, pid.formula)
        val before = field(R.id.etBefore, pid.before)
        val after = field(R.id.etAfter, pid.after)
        val enabled = form.findViewById<CheckBox>(R.id.cbEnabled).apply { isChecked = pid.enabled }
        val targets = listOf<Sensor?>(null) + Sensor.CUSTOM_TARGETS
        fun spinner(id: Int, items: List<String>, selected: Int) = form.findViewById<Spinner>(id).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selected)
        }
        val unit = spinner(R.id.spUnit, FormulaUnit.values().map { it.label.ifEmpty { "Other" } }, pid.unit.ordinal)
        val target = spinner(R.id.spTarget, targets.map { it?.label ?: "None, list only" }, targets.indexOf(pid.target))

        fun current() = pid.copy(
            name = name.text.toString().trim(),
            header = header.text.toString().uppercase().trim(),
            request = request.text.toString().uppercase().replace(" ", ""),
            formula = formula.text.toString().uppercase().trim(),
            before = before.text.toString().trim(),
            after = after.text.toString().trim(),
            unit = FormulaUnit.values()[unit.selectedItemPosition],
            target = targets[target.selectedItemPosition],
            enabled = enabled.isChecked
        )

        val result = form.findViewById<TextView>(R.id.tvTestResult)
        form.findViewById<Button>(R.id.btnTestPid).setOnClickListener {
            val p = current()
            val problem = p.problem()
            if (problem != null) { result.text = problem; return@setOnClickListener }
            result.text = "Asking the vehicle..."
            activity.lifecycleScope.launch {
                result.text = try {
                    val raw = ObdManager.testCustomPid(p)
                    val value = p.evaluate(raw)
                    "Reply: ${raw.replace('\r', ' ').ifBlank { "none" }}\nResult: ${value?.let(p::display) ?: "the reply doesn't match this request"}"
                } catch (e: IOException) {
                    e.message
                }
            }
        }

        val dialog = AlertDialog.Builder(activity).setTitle("Sensor").setView(form)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .apply { if (CustomPid.DEFAULTS.none { it.id == pid.id }) setNeutralButton("Delete") { _, _ -> AppSettings.deleteCustomPid(pid.id) } }
            .show()
        // Set here so an invalid sensor keeps the form open instead of discarding it.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val p = current()
            val problem = p.problem()
            if (problem != null) result.text = problem else { AppSettings.saveCustomPid(p); dialog.dismiss() }
        }
    }

    companion object {
        val SENSOR_GROUPS = listOf(
            "ENGINE" to listOf(
                Sensor.RPM, Sensor.SPEED, Sensor.LOAD, Sensor.TORQUE, Sensor.THROTTLE, Sensor.ACCELERATOR, Sensor.TIMING,
                Sensor.COOLANT, Sensor.OIL, Sensor.INTAKE_AIR, Sensor.MAF, Sensor.MANIFOLD, Sensor.RUN_TIME
            ),
            "TRANSMISSION" to listOf(Sensor.TRANS_PAN, Sensor.TRANS_CONVERTER, Sensor.GEAR, Sensor.LOCKUP, Sensor.TURBINE),
            "FUEL" to listOf(
                Sensor.FUEL_LEVEL, Sensor.FUEL_RATE, Sensor.FUEL_PRESSURE, Sensor.STFT, Sensor.STFT_B2, Sensor.LTFT, Sensor.LTFT_B2,
                Sensor.AIR_FUEL, Sensor.AIR_FUEL_B1, Sensor.AIR_FUEL_B2
            ),
            "EXHAUST" to listOf(
                Sensor.CATALYST, Sensor.CATALYST_B2, Sensor.CATALYST_REAR_B1, Sensor.CATALYST_REAR_B2,
                Sensor.O2_B1, Sensor.O2_B2, Sensor.O2_REAR_B1, Sensor.O2_REAR_B2
            ),
            "TIRES" to Sensor.TIRES.toList(),
            "ELECTRICAL AND BODY" to listOf(
                Sensor.BATTERY, Sensor.ECU_VOLTS, Sensor.AMBIENT, Sensor.CABIN, Sensor.BAROMETER,
                Sensor.ODOMETER, Sensor.CODES_CLEARED
            )
        )

        val COOLANT = GaugeInfo("Coolant", Sensor.COOLANT, 120f, 250f, "#E91E63", true)
        val OIL = GaugeInfo("Oil Temp", Sensor.OIL, 100f, 260f, "#FF5252", true)
        val INTAKE_AIR = GaugeInfo("Intake Air", Sensor.INTAKE_AIR, 0f, 200f, "#4CAF50")
        val THROTTLE = GaugeInfo("Throttle", Sensor.THROTTLE, 0f, 100f, "#FFC107")
        val MASS_AIR = GaugeInfo("Mass Air", Sensor.MAF, 0f, 300f, "#4CAF50")
        val CATALYST = GaugeInfo("Cat Temp", Sensor.CATALYST, 500f, 1800f, "#FF4081", true)
        val PAN = GaugeInfo("Trans Pan", Sensor.TRANS_PAN, 100f, 240f, "#FF9800", true)
        val CONVERTER = GaugeInfo("Converter", Sensor.TRANS_CONVERTER, 100f, 250f, "#FF5722", true)
    }
}

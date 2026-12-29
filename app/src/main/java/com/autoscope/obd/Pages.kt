package com.autoscope.obd

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Environment
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

enum class PageGroup(val title: String) {
    GAUGES("Gauges"), READINGS("Live readings"), DRIVING("Driving"), CARE("Health and service"), SETUP("Setup")
}

enum class Page(val title: String, val layout: Int, val group: PageGroup) {
    DASHBOARD("Dashboard", R.layout.page_speedo, PageGroup.GAUGES),
    INTAKE("Engine bay", R.layout.page_gauges, PageGroup.GAUGES),
    AIR_FLOW("Air flow", R.layout.page_gauges, PageGroup.GAUGES),
    TRANSMISSION("Transmission and load", R.layout.page_gauges, PageGroup.GAUGES),
    TIRES("Tire pressure", R.layout.page_gauges, PageGroup.GAUGES),
    STABILITY("Stability and wheels", R.layout.page_gauges, PageGroup.GAUGES),
    POWERTRAIN("Powertrain and fuel", R.layout.page_gauges, PageGroup.GAUGES),
    REAR("Rear axle and exhaust", R.layout.page_gauges, PageGroup.GAUGES),
    FRONT("Front suspension", R.layout.page_gauges, PageGroup.GAUGES),
    MANIFOLD("Intake and manifold", R.layout.page_gauges, PageGroup.GAUGES),
    ANALYSIS("Health analysis", R.layout.page_panel, PageGroup.CARE),
    GRAPH("Live graph", R.layout.page_graph, PageGroup.READINGS),
    TRIP("Trip computer", R.layout.page_trip, PageGroup.DRIVING),
    SETTINGS("Settings", R.layout.page_settings, PageGroup.SETUP),
    GARAGE("Maintenance", R.layout.page_digital_garage, PageGroup.CARE),
    ADVANCED("Advanced diagnostics", R.layout.page_advanced_diag, PageGroup.READINGS),
    VITALS("Engine vitals", R.layout.page_engine_vitals, PageGroup.READINGS),
    SENSORS("All sensors", R.layout.page_panel, PageGroup.READINGS),
    TOW("Tow mode", R.layout.page_panel, PageGroup.DRIVING),
    CODES("Trouble codes", R.layout.page_panel, PageGroup.CARE),
    HISTORY("Trip history", R.layout.page_panel, PageGroup.DRIVING),
    CUSTOM("Custom sensors", R.layout.page_panel, PageGroup.SETUP),
    INCLINE("Pitch and roll", R.layout.page_panel, PageGroup.READINGS)
}

/** [min], [max] and [warnAbove] are in the sensor's stored (imperial) units. */
data class GaugeInfo(
    val title: String, val sensor: Sensor, val min: Float, val max: Float, val showPeak: Boolean = false, val warnAbove: Float? = null
) {
    fun draw(value: Float, metric: Boolean, scale: Float = 1f): Bitmap = GaugeRenderer.drawCircularGauge(
        value = value, min = min, max = max,
        unit = Units.label(sensor.quantity, metric),
        displayValue = Units.number(sensor.quantity, value, metric),
        label = title,
        warning = if (warnAbove != null && value > warnAbove) Palette.critical else null,
        peakValue = if (showPeak) ObdManager.peak(sensor) else null,
        scale = scale
    )

    /** Gauges shown in more than one place, on the phone and the car screen. */
    companion object {
        val COOLANT = GaugeInfo("Coolant", Sensor.COOLANT, 120f, 250f, true, 220f)
        val OIL = GaugeInfo("Oil temp", Sensor.OIL, 100f, 260f, true)
        val INTAKE_AIR = GaugeInfo("Intake air", Sensor.INTAKE_AIR, 0f, 200f)
        val THROTTLE = GaugeInfo("Throttle", Sensor.THROTTLE, 0f, 100f)
        val MASS_AIR = GaugeInfo("Mass air", Sensor.MAF, 0f, 300f)
        val CATALYST = GaugeInfo("Cat temp B1", Sensor.CATALYST, 500f, 1800f, true)
        val PAN = GaugeInfo("Trans pan", Sensor.TRANS_PAN, 100f, 240f, true, 215f)
        val CONVERTER = GaugeInfo("Converter", Sensor.TRANS_CONVERTER, 100f, 250f, true, 225f)
        val LOAD = GaugeInfo("Engine load", Sensor.LOAD, 0f, 100f)
        val FUEL = GaugeInfo("Fuel", Sensor.FUEL_LEVEL, 0f, 100f)
    }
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
            Page.INTAKE -> gauges(
                R.drawable.art_engine_bay, GaugeInfo.COOLANT, GaugeInfo.INTAKE_AIR,
                GaugeInfo("Ambient", Sensor.AMBIENT, 0f, 150f), GaugeInfo.OIL
            )
            Page.AIR_FLOW -> gauges(
                R.drawable.art_engine, GaugeInfo.INTAKE_AIR, GaugeInfo.MASS_AIR,
                GaugeInfo.THROTTLE, GaugeInfo("Pedal", Sensor.ACCELERATOR, 0f, 100f)
            )
            Page.TRANSMISSION -> gauges(
                R.drawable.art_chassis, GaugeInfo.PAN, GaugeInfo.CONVERTER,
                GaugeInfo.LOAD, GaugeInfo("Turbine", Sensor.TURBINE, 0f, 8000f)
            )
            Page.TIRES -> {
                fun tire(title: String, sensor: Sensor) = GaugeInfo(title, sensor, 0f, 50f)
                gauges(
                    R.drawable.art_chassis_up, tire("Front left", Sensor.TIRE_FL), tire("Rear left", Sensor.TIRE_RL),
                    tire("Front right", Sensor.TIRE_FR), tire("Rear right", Sensor.TIRE_RR)
                )
                // Say why rather than showing an empty page.
                ObdManager.available.show { available ->
                    if (available != null && Sensor.TIRE_FL !in available) {
                        view.findViewById<TextView>(R.id.tvPageTitle).text = "Tire pressure: no reply, see Custom sensors"
                    }
                }
            }
            Page.STABILITY -> {
                fun wheel(title: String, sensor: Sensor) = GaugeInfo(title, sensor, 0f, 120f)
                gauges(
                    R.drawable.art_chassis_up, wheel("Wheel FL", Sensor.WHEEL_FL), wheel("Wheel RL", Sensor.WHEEL_RL),
                    GaugeInfo("Steering", Sensor.STEERING, -600f, 600f), GaugeInfo("Turning", Sensor.YAW_RATE, -50f, 50f),
                    wheel("Wheel FR", Sensor.WHEEL_FR), wheel("Wheel RR", Sensor.WHEEL_RR),
                    GaugeInfo("Side G", Sensor.SIDE_G, -1f, 1f), GaugeInfo("Forward G", Sensor.FORWARD_G, -1f, 1f)
                )
            }
            Page.POWERTRAIN -> gauges(
                R.drawable.art_engine, GaugeInfo.COOLANT, GaugeInfo.THROTTLE, GaugeInfo.INTAKE_AIR, GaugeInfo.MASS_AIR,
                GaugeInfo("Air fuel B1", Sensor.AIR_FUEL_B1, 10f, 20f), GaugeInfo("Air fuel B2", Sensor.AIR_FUEL_B2, 10f, 20f),
                GaugeInfo("AF target", Sensor.AIR_FUEL, 10f, 20f), GaugeInfo.CATALYST
            )
            // The Tundra has no differential or brake sensors on OBD, so these pages show real ones.
            Page.REAR -> gauges(
                R.drawable.art_rear, GaugeInfo.PAN, GaugeInfo.CATALYST,
                GaugeInfo.FUEL, GaugeInfo("Cat temp B2", Sensor.CATALYST_B2, 500f, 1800f, true)
            )
            Page.FRONT -> gauges(R.drawable.art_front, GaugeInfo.CONVERTER, GaugeInfo.COOLANT, GaugeInfo.PAN, GaugeInfo.OIL)
            Page.MANIFOLD -> gauges(
                R.drawable.art_intake, GaugeInfo.INTAKE_AIR, GaugeInfo.MASS_AIR,
                GaugeInfo.THROTTLE, GaugeInfo("Torque", Sensor.TORQUE, 0f, 450f, true)
            )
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

    /** Artwork with the first half of the gauges on its left and the rest on its right, or below it in portrait. */
    private fun gauges(art: Int, vararg all: GaugeInfo) {
        view.findViewById<ImageView>(R.id.art).setImageResource(art)
        val screen = activity.resources.configuration
        val landscape = screen.orientation == Configuration.ORIENTATION_LANDSCAPE
        val perRow = if (landscape) all.size / 4 else 1
        // Portrait gauges are half the screen wide, or smaller when there are many. The artwork gets the rest.
        val sizeDp = if (landscape) (if (perRow == 1) 152f else 128f)
        else minOf((screen.screenWidthDp - 32) / 2f, screen.screenHeightDp * 0.66f / (all.size / 2))
        val size = (sizeDp * activity.resources.displayMetrics.density).toInt()
        fun fill(column: LinearLayout, infos: List<GaugeInfo>) {
            column.removeAllViews()
            for (infosInRow in infos.chunked(perRow)) {
                val row = LinearLayout(activity)
                for (info in infosInRow) {
                    val image = ImageView(activity).apply { contentDescription = info.title }
                    row.addView(image, LinearLayout.LayoutParams(if (landscape) size else 0, MATCH_PARENT, if (landscape) 0f else 1f)
                        .apply { setMargins(4, 4, 4, 4) })
                    gauge(image, info, size / GaugeRenderer.SIZE.toFloat())
                }
                column.addView(row, if (landscape) LinearLayout.LayoutParams(WRAP_CONTENT, 0, 1f) else LinearLayout.LayoutParams(MATCH_PARENT, size))
            }
        }
        scope.launch { ObdManager.watch(all.map { it.sensor }.toSet()) }
        fill(view.findViewById(R.id.gaugesStart), all.take(all.size / 2))
        fill(view.findViewById(R.id.gaugesEnd), all.drop(all.size / 2))
    }

    private fun gauge(image: ImageView, info: GaugeInfo, scale: Float) {
        image.setOnClickListener { activity.showExpandedGauge(info) }
        combine(ObdManager.flow(info.sensor), metric) { v, m -> info.draw(v, m, scale) }.show { image.setImageBitmap(it) }
        // Hide gauges this truck can't fill, but leave them visible until that's known.
        ObdManager.available.show { image.visibility = if (it == null || info.sensor in it) View.VISIBLE else View.INVISIBLE }
    }

    private fun text(id: Int, vararg sensors: Sensor) {
        val target = view.findViewById<TextView>(id) ?: return
        combine<Any?, String>(sensors.map { ObdManager.flow(it) } + metric) {
            sensors.joinToString(" / ") { s -> Units.text(s.quantity, ObdManager[s], metric.value) }
        }.show { target.text = it }
    }

    /** Text above the cards, taking no space when there isn't any. */
    private fun message(text: String) {
        panelText.text = text
        panelText.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun demoNote(demo: Boolean) = if (demo) "Demo data, not from your truck" else ""

    /** Everything this truck answers, refreshed twice a second. */
    private fun allSensors() {
        val list = sectionList()
        scope.launch { ObdManager.watch(SENSOR_GROUPS.flatMap { it.second }.toSet()) }
        scope.launch {
            while (true) {
                val available = ObdManager.available.value
                message(if (available == null) "Connect to the truck to see every reading it gives." else demoNote(ObdManager.isDemo.value))
                list.show(SENSOR_GROUPS.mapNotNull { (title, sensors) ->
                    sensors.filter { available != null && it in available }.ifEmpty { null }?.let { known ->
                        Section(title, known.map { Line(it.label, Units.text(it.quantity, ObdManager[it], metric.value)) })
                    }
                })
                delay(500)
            }
        }
    }

    private fun bindHud() {
        val hud = view.findViewById<TextView>(R.id.tvGlobalHud) ?: return
        combine(
            ObdManager.flow(Sensor.SPEED), ObdManager.flow(Sensor.RPM), ObdManager.isNightMode, Palette.accent, metric
        ) { speed, rpm, night, accent, m ->
            hud.setTextColor(if (night) Palette.night else accent)
            "${Units.text(Quantity.SPEED, speed, m)}    ${Units.text(Quantity.RPM, rpm, m)}    " +
                "Gear ${ObdManager.currentGear.value}    Load ${Units.text(Quantity.PERCENT, ObdManager[Sensor.LOAD], m)}"
        }.show { hud.text = it }
    }

    private fun dashboard() {
        val speedo = view.findViewById<ImageView>(R.id.ivHeroSpeed)
        combine(ObdManager.flow(Sensor.SPEED), ObdManager.alert, metric) { speed, alert, m ->
            GaugeRenderer.drawSpeedometer(speed, ObdManager.currentGear.value, ObdManager.peak(Sensor.SPEED), Palette.of(alert), m, 3f)
        }.show { speedo.setImageBitmap(it) }
        val tach = view.findViewById<ImageView>(R.id.ivTachometer)
        ObdManager.flow(Sensor.RPM).show { tach.setImageBitmap(GaugeRenderer.drawTachometer(it, ObdManager.peak(Sensor.RPM), 3f)) }

        fun corner(id: Int, label: String, sensor: Sensor) =
            combine(ObdManager.flow(sensor), metric) { v, m -> figure(label, Units.text(sensor.quantity, v, m)) }
                .show { view.findViewById<TextView>(id).text = it }
        corner(R.id.tvMetaTL, "Coolant", Sensor.COOLANT)
        corner(R.id.tvMetaTR, "Intake", Sensor.INTAKE_AIR)
        corner(R.id.tvMetaBL, "Battery", Sensor.BATTERY)
        corner(R.id.tvMetaBR, "Fuel", Sensor.FUEL_LEVEL)
    }

    private fun analysis() {
        val list = sectionList()
        message("")
        scope.launch {
            while (true) {
                val m = metric.value
                val history = withContext(Dispatchers.IO) { TundraScopeApp.trips(activity).recent() }
                val live = ObdManager.currentTrip.value.takeIf { ObdManager.connectionState.value == ConnectionState.CONNECTED }
                val subject = live ?: history.firstOrNull { !it.isTowLog }
                val past = history.count { !it.isTowLog && it.id != subject?.id && it.towed == subject?.towed }
                val findings = subject?.let { HealthAnalysis.analyze(it, history, m) }.orEmpty()
                val drive = when {
                    subject == null -> listOf("No drives recorded yet.")
                    findings.isNotEmpty() -> findings
                    past < HealthAnalysis.MIN_HISTORY ->
                        listOf("Learning what's normal for this truck: $past of ${HealthAnalysis.MIN_HISTORY} drives recorded.")
                    else -> listOf("Nothing unusual compared with your last $past drives.")
                }
                val service = MaintenanceManager.dueSoon().ifEmpty { listOf("No maintenance due.") }
                list.show(listOf(
                    Section(if (live != null) "This drive" else "Last drive", drive.map { Line(it) }),
                    Section("Service", service.map { Line(it) })
                ))
                delay(5_000)
            }
        }
    }

    private fun trip() {
        fun set(id: Int, value: String, label: String) { view.findViewById<TextView>(id).text = figure(label, value) }
        ObdManager.liveMpg.show { set(R.id.tvLiveMpg, mpg(it), "MPG now") }
        scope.launch {
            val typical = withContext(Dispatchers.IO) { HealthAnalysis.typicalMpg(TundraScopeApp.trips(activity).recent()) }
            combine(ObdManager.currentTrip, ObdManager.flow(Sensor.FUEL_LEVEL), AppSettings.tankGallons) { t, fuel, tank ->
                Triple(t, fuel, tank)
            }.collect { (t, fuel, tank) ->
                set(R.id.tvAvgMpg, mpg(t?.mpg ?: Float.NaN), "MPG this trip")
                set(R.id.tvDistance, "%.2f".format(t?.miles ?: 0.0), "Miles")
                set(R.id.tvFuelUsed, "%.2f".format(t?.gallons ?: 0.0), "Gallons used")
                // Early in a drive the average swings wildly, so prefer recent history.
                val economy = if (!typical.isNaN()) typical else if ((t?.miles ?: 0.0) > 5) t!!.mpg else Float.NaN
                val range = HealthAnalysis.milesToEmpty(fuel, tank, economy)
                set(R.id.tvRange, if (range.isNaN()) Units.NO_DATA else "About %.0f miles".format(range), "Range on a %.1f gallon tank".format(tank))
            }
        }
    }

    private fun mpg(v: Float) = if (v.isNaN()) Units.NO_DATA else "%.1f".format(v)

    private fun settings() {
        fun color(id: Int, colorId: Int) {
            val button = view.findViewById<MaterialButton>(id)
            val color = ContextCompat.getColor(activity, colorId)
            button.setOnClickListener { Palette.accent.value = color }
            Palette.accent.show {
                button.isSelected = it == color
                button.icon = if (it == color) ContextCompat.getDrawable(activity, R.drawable.ic_check) else null
            }
        }
        color(R.id.btnColorWhite, R.color.accent_white)
        color(R.id.btnColorBlue, R.color.accent_blue)
        color(R.id.btnColorGreen, R.color.accent_green)

        val units = view.findViewById<Button>(R.id.btnToggleUnits)
        metric.show { units.text = if (it) "Metric (km/h, °C)" else "Imperial (mph, °F)" }
        units.setOnClickListener { AppSettings.toggleMetric() }
        val voice = view.findViewById<SwitchMaterial>(R.id.btnVoice)
        AppSettings.voiceAlerts.show { voice.isChecked = it }
        voice.setOnClickListener { AppSettings.toggleVoice() }
        val tank = view.findViewById<Button>(R.id.btnTank)
        AppSettings.tankGallons.show { tank.text = "%.1f gallons".format(it) }
        tank.setOnClickListener { AppSettings.toggleTank() }

        val log = view.findViewById<Button>(R.id.btnToggleLogging)
        val status = view.findViewById<TextView>(R.id.tvLogStatus)
        CsvLogger.isLogging.show { logging ->
            val path = CsvLogger.path.value
            log.text = if (logging) "Stop" else "Start"
            log.backgroundTintList = ColorStateList.valueOf(if (logging) Palette.brand else Palette.surfaceHigh)
            status.text = if (logging) "Logging to: $path" else if (path.isNotEmpty()) "Saved: $path" else "Saves readings to a file"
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
        MaintenanceManager.totalMileage.show { odometer.text = figure("Odometer", "%,.0f miles".format(it)) }
        view.findViewById<Button>(R.id.btnOdometer).setOnClickListener {
            val reported = ObdManager[Sensor.ODOMETER].takeIf { !it.isNaN() && !ObdManager.isDemo.value }
            val input = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText("%.0f".format(reported?.toDouble() ?: MaintenanceManager.totalMileage.value))
            }
            val padding = (20 * activity.resources.displayMetrics.density).toInt()
            val box = FrameLayout(activity).apply { setPadding(padding, 0, padding, 0); addView(input) }
            AlertDialog.Builder(activity).setTitle(if (reported != null) "Odometer reported by the truck" else "Odometer from the dash").setView(box)
                .setPositiveButton("Save") { _, _ -> input.text.toString().toDoubleOrNull()?.let(MaintenanceManager::setOdometer) }
                .setNegativeButton("Cancel", null).show()
        }
        fun service(textId: Int, buttonId: Int, label: String, miles: Flow<Float>, reset: () -> Unit) {
            miles.show {
                view.findViewById<TextView>(textId).text =
                    if (it < 0) figure("$label overdue by", "%,.0f miles".format(-it)) else figure("$label in", "%,.0f miles".format(it))
            }
            view.findViewById<Button>(buttonId).setOnClickListener {
                AlertDialog.Builder(activity).setTitle("Mark as done today?").setMessage(label)
                    .setPositiveButton("Done today") { _, _ -> reset() }.setNegativeButton("Cancel", null).show()
            }
        }
        service(R.id.tvOilStatus, R.id.btnResetOil, "Oil change", MaintenanceManager.milesUntilOilChange, MaintenanceManager::resetOilChange)
        service(R.id.tvTireStatus, R.id.btnResetTires, "Tire rotation", MaintenanceManager.milesUntilTireRotation, MaintenanceManager::resetTireRotation)
        service(R.id.tvTransStatus, R.id.btnResetTrans, "Trans fluid", MaintenanceManager.milesUntilTransFluid, MaintenanceManager::resetTransFluid)
    }

    private val panelText: TextView get() = view.findViewById(R.id.panelText)
    private fun sectionList() = SectionList(view.findViewById(R.id.panelList))

    private fun button(id: Int, text: String, onClick: () -> Unit): Button = view.findViewById<Button>(id).apply {
        this.text = text
        visibility = View.VISIBLE
        setOnClickListener { onClick() }
    }

    private fun tow() {
        val list = sectionList()
        val toggle = button(R.id.panelButton1, "") { ObdManager.setTowMode(!ObdManager.towMode.value) }
        ObdManager.towMode.show { toggle.text = if (it) "End tow" else "Start tow" }
        // currentTrip changes with every reading, which keeps the temperatures and gear up to date.
        combine(ObdManager.towMode, ObdManager.currentTow, ObdManager.panRise, metric, ObdManager.currentTrip) { on, tow, rise, m, _ ->
            fun live(label: String, sensor: Sensor) = Line(label, Units.text(sensor.quantity, ObdManager[sensor], m))
            listOf(
                Section("Right now", listOf(
                    live("Trans pan", Sensor.TRANS_PAN), live("Converter", Sensor.TRANS_CONVERTER), Line("Trans pan trend", trend(rise, m)),
                    Line("Gear", ObdManager.currentGear.value), live("Converter clutch", Sensor.LOCKUP)
                )),
                when {
                    tow != null -> Section(if (on) "This tow" else "Last tow", towDetails(tow, m))
                    on -> Section("This tow", "Waiting for the vehicle...")
                    else -> Section("About tow mode", "Warns you before the transmission overheats, based on how fast it's heating up, " +
                        "and saves a summary when you finish.")
                }
            )
        }.show {
            message(demoNote(ObdManager.isDemo.value))
            list.show(it)
        }
    }

    private fun trend(rise: Float, metric: Boolean): String {
        if (rise.isNaN()) return "Needs a minute of driving"
        val perMinute = if (metric) rise * 5f / 9f else rise
        val unit = Units.label(Quantity.TEMPERATURE, metric)
        return if (kotlin.math.abs(perMinute) < 0.5f) "Steady" else "%+.1f%s per minute".format(perMinute, unit)
    }

    private fun towDetails(t: TripSummary, m: Boolean): List<Line> {
        fun peak(label: String, value: Float) = Line(label, Units.text(Quantity.TEMPERATURE, value, m))
        return listOf(
            Line("Distance", "%.1f miles".format(t.miles)), Line("Time", "${t.minutes} min"), Line("Fuel economy", "${mpg(t.mpg)} mpg"),
            peak("Peak trans pan", t.peakPan), peak("Peak converter", t.peakConverter), peak("Peak coolant", t.peakCoolant),
            Line("Time over ${Units.text(Quantity.TEMPERATURE, AlertEngine.PAN_HOT, m)}", hotTime(t), alert = t.hotSeconds > 0)
        )
    }

    private fun hotTime(t: TripSummary) = "%d:%02d".format(t.hotSeconds / 60, t.hotSeconds % 60)

    private fun codes() {
        val list = sectionList()
        val buttons = mutableListOf<Button>()
        var job: Job? = null
        val run = { block: suspend () -> List<Section> ->
            if (job?.isActive != true) {
                buttons.forEach { it.isEnabled = false }
                message("Reading...")
                list.show(emptyList())
                job = scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { block() }
                        message(demoNote(ObdManager.isDemo.value))
                        list.show(result)
                    } catch (e: IOException) {
                        message(e.message ?: "Could not reach the vehicle")
                    } finally {
                        buttons.forEach { it.isEnabled = true }
                    }
                }
            }
        }
        fun offerToShare() {
            buttons += button(R.id.panelButton4, "Share") {
                val log = ObdManager.lastModuleScan?.log() ?: return@button
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "TundraScope system scan").putExtra(Intent.EXTRA_TEXT, log)
                activity.startActivity(Intent.createChooser(send, "Share the scan"))
            }
        }
        val previous = ObdManager.lastModuleScan
        message(if (previous != null) demoNote(previous.demo) else "")
        list.show(
            previous?.sections() ?: listOf(
                Section("Engine", "Checks the engine and transmission. Takes a few seconds."),
                Section("All systems", "Also checks ABS, airbags, tire pressure, climate and any other system it can find. It only reads. " +
                    "Takes a minute or two, with the truck parked and the ignition on.")
            )
        )
        if (previous != null) offerToShare()

        buttons += button(R.id.panelButton1, "Engine") {
            run {
                report(ObdManager.readDiagnostics()) +
                    Section("Other systems", "ABS, airbags and other systems weren't checked. Use All systems for those.")
            }
        }
        buttons += button(R.id.panelButton3, "All systems") {
            run {
                val scan = ObdManager.scanModules { step -> panelText.post { message(step) } }
                val saved = if (scan.demo) emptyList() else listOf(Section("Saved scan", save(scan)))
                val engine = report(ObdManager.readDiagnostics())
                panelText.post { offerToShare() }
                engine + scan.sections() + saved
            }
        }
        buttons += button(R.id.panelButton2, "Clear codes") {
            AlertDialog.Builder(activity).setTitle("Clear engine and transmission codes?")
                .setMessage("This turns off the check engine light and also erases the freeze frame and emissions readiness, " +
                    "which take several drives to come back. Scan and note the codes first. Ignition on, engine off.")
                .setPositiveButton("Clear codes") { _, _ ->
                    run {
                        if (ObdManager.clearCodes()) listOf(Section("Result", "Codes cleared.")) + report(ObdManager.readDiagnostics())
                        else throw IOException("The vehicle didn't confirm the clear. Check that the ignition is on and the engine is off.")
                    }
                }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun save(scan: ModuleScan): String = try {
        val file = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "TundraScope_Scan_${scan.timeMs}.txt")
        file.writeText(scan.log())
        file.absolutePath
    } catch (e: IOException) {
        "Couldn't save the scan: ${e.message}"
    }

    private fun report(r: DiagnosticReport): List<Section> {
        val m = metric.value
        val sections = mutableListOf(
            if (r.codes.isEmpty()) Section("Engine and transmission", "No codes reported")
            else Section("Engine and transmission", r.codes.map { Line(it.code, it.status.label, it.description, alert = true) })
        )
        r.freezeFrame?.let { f ->
            sections += Section("When ${f.code} was set", f.values.map { (s, v) -> Line(s.label, Units.text(s.quantity, v, m)) })
        }
        r.readiness?.let { rd ->
            val waiting = rd.monitors.filter { !it.complete }.map { it.name }
            sections += Section("Emissions", listOf(
                Line("Check engine light", if (rd.checkEngineLight) "On" else "Off", alert = rd.checkEngineLight),
                Line("Emissions monitors", if (waiting.isEmpty()) "All ready" else "Not ready", waiting.joinToString())
            ))
        }
        return sections
    }

    private fun history() {
        val list = sectionList()
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        scope.launch {
            val trips = withContext(Dispatchers.IO) { TundraScopeApp.trips(activity).recent() }
            val m = metric.value
            fun temp(v: Float) = Units.text(Quantity.TEMPERATURE, v, m)
            message(if (trips.isEmpty()) "No drives recorded yet. Drives are saved automatically once you've gone a tenth of a mile." else "")
            list.show(trips.map { t ->
                val kind = if (t.isTowLog) "Tow" else if (t.towed) "Drive, towing" else "Drive"
                val hot = if (t.hotSeconds > 0) "\n${hotTime(t)} over ${temp(AlertEngine.PAN_HOT)}" else ""
                Section("$kind, ${format.format(Date(t.startMs))}", listOf(Line(
                    "%.1f miles in %d min".format(t.miles, t.minutes), "${mpg(t.mpg)} mpg",
                    "Peaks: pan ${temp(t.peakPan)}, converter ${temp(t.peakConverter)}, coolant ${temp(t.peakCoolant)}$hot"
                )))
            })
        }
    }

    private fun incline() {
        val image = view.findViewById<ImageView>(R.id.panelImage).apply { visibility = View.VISIBLE }
        if (activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
            // Side by side only suits landscape.
            val body = image.parent as LinearLayout
            body.orientation = LinearLayout.VERTICAL
            for (i in 0 until body.childCount) body.getChildAt(i).layoutParams =
                LinearLayout.LayoutParams(MATCH_PARENT, 0, if (i == 0) 3f else 1f)
        }
        button(R.id.panelButton1, "Set level") { Attitude.setLevel() }
        Attitude.isLevelSet.show { set ->
            message(if (set) "Relative to where you set level. Tap Set level again if you move the phone."
            else "Mount the phone upright facing you, park on level ground, then tap Set level.")
        }
        Attitude.tilt.show { image.setImageBitmap(GaugeRenderer.drawInclinometer(it.pitch, it.roll, 3f)) }
        scope.launch {
            Attitude.acquire(activity)
            try { kotlinx.coroutines.awaitCancellation() } finally { Attitude.release(activity) }
        }
    }

    private fun customSensors() {
        message("Tap a sensor to edit its request or formula. Only read requests are allowed.")
        val list = sectionList()
        button(R.id.panelButton1, "Add sensor") {
            edit(CustomPid("custom_${System.currentTimeMillis()}", "", "7E0", "", "A", FormulaUnit.OTHER))
        }
        button(R.id.panelButton2, "Restore defaults") {
            AlertDialog.Builder(activity).setTitle("Restore the built-in sensors?")
                .setMessage("Your changes to the built-in sensors are undone. Sensors you added are kept.")
                .setPositiveButton("Restore") { _, _ -> AppSettings.restoreDefaultPids() }.setNegativeButton("Cancel", null).show()
        }
        combine(AppSettings.customPids, ObdManager.customValues) { pids, values ->
            listOf(Section("Sensors", pids.map { pid ->
                val value = if (!pid.enabled) "Off" else values[pid.id]?.let(pid::display) ?: Units.NO_DATA
                Line(pid.name, value, "${pid.header} ${pid.request}   ${pid.formula}") { edit(pid) }
            }))
        }.show(list::show)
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
            "Engine" to listOf(
                Sensor.RPM, Sensor.SPEED, Sensor.LOAD, Sensor.TORQUE, Sensor.THROTTLE, Sensor.ACCELERATOR, Sensor.TIMING,
                Sensor.COOLANT, Sensor.OIL, Sensor.INTAKE_AIR, Sensor.MAF, Sensor.MANIFOLD, Sensor.RUN_TIME
            ),
            "Transmission" to listOf(Sensor.TRANS_PAN, Sensor.TRANS_CONVERTER, Sensor.GEAR, Sensor.LOCKUP, Sensor.TURBINE),
            "Fuel" to listOf(
                Sensor.FUEL_LEVEL, Sensor.FUEL_RATE, Sensor.FUEL_PRESSURE, Sensor.STFT, Sensor.STFT_B2, Sensor.LTFT, Sensor.LTFT_B2,
                Sensor.AIR_FUEL, Sensor.AIR_FUEL_B1, Sensor.AIR_FUEL_B2
            ),
            "Exhaust" to listOf(
                Sensor.CATALYST, Sensor.CATALYST_B2, Sensor.CATALYST_REAR_B1, Sensor.CATALYST_REAR_B2,
                Sensor.O2_B1, Sensor.O2_B2, Sensor.O2_REAR_B1, Sensor.O2_REAR_B2
            ),
            "Tires" to Sensor.TIRES.toList() + listOf(Sensor.TIRE_TEMP_FL, Sensor.TIRE_TEMP_FR, Sensor.TIRE_TEMP_RL, Sensor.TIRE_TEMP_RR),
            "Brakes and stability" to listOf(
                Sensor.WHEEL_FL, Sensor.WHEEL_FR, Sensor.WHEEL_RL, Sensor.WHEEL_RR, Sensor.STEERING, Sensor.SIDE_G, Sensor.FORWARD_G,
                Sensor.YAW_RATE, Sensor.BRAKE_PEDAL, Sensor.PARKING_BRAKE, Sensor.ABS_LIGHT, Sensor.BRAKE_LIGHT,
                Sensor.ABS_ACTIVE, Sensor.TRACTION_CONTROL, Sensor.STABILITY_CONTROL
            ),
            "Climate" to listOf(
                Sensor.CABIN, Sensor.EVAPORATOR, Sensor.BLOWER, Sensor.AIR_INLET_DOOR, Sensor.AIR_MIX_DOOR, Sensor.AIR_OUTLET_DOOR
            ),
            "Electrical and body" to listOf(
                Sensor.BATTERY, Sensor.ECU_VOLTS, Sensor.CLUSTER_VOLTS, Sensor.AMBIENT, Sensor.BAROMETER,
                Sensor.ODOMETER, Sensor.SINCE_OIL_CHANGE, Sensor.CODES_CLEARED
            )
        )
    }
}

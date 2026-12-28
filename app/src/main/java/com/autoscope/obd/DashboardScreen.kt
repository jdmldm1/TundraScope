package com.autoscope.obd

import android.graphics.Bitmap
import android.graphics.Color
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

enum class CarMode(val label: String) {
    TOWING("Towing & Drivetrain"), SPORT("TRD Sport / 0-60"), OVERLAND("Overland / Trail")
}

/**
 * Android Auto gauges. Values are drawn inside the gauge images and the item titles stay fixed,
 * because the car only treats a refresh as free when the text hasn't changed.
 */
class DashboardScreen(carContext: CarContext) : Screen(carContext) {

    var mode = CarMode.TOWING

    init {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    invalidate()
                    delay(1_000)
                }
            }
        }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = Attitude.acquire(carContext)
            override fun onStop(owner: LifecycleOwner) = Attitude.release(carContext)
        })
    }

    override fun onGetTemplate(): Template {
        ObdManager.alert.value?.let { return alertTemplate(it) }

        val items = when (mode) {
            CarMode.TOWING -> listOf(pan(), speed(), converter(), coolant(), rpm(), battery())
            CarMode.SPORT -> listOf(launch(), speed(), load(), pan(), rpm(), battery())
            CarMode.OVERLAND -> listOf(coolant(), speed(), fuel(), pan(), converter(), tilt())
        }
        val list = ItemList.Builder().apply { items.forEach(::addItem) }.build()
        return GridTemplate.Builder()
            .setTitle(mode.label)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(
                // The car allows only one titled button here, so everything else lives in the menu.
                ActionStrip.Builder().addAction(
                    Action.Builder().setTitle("Menu").setOnClickListener {
                        screenManager.push(CarMenuScreen(carContext, this))
                    }.build()
                ).build()
            )
            .setSingleList(list)
            .build()
    }

    private fun alertTemplate(alert: Alert): Template =
        MessageTemplate.Builder(alert.text)
            .setTitle("Vehicle alert")
            .setIcon(CarIcon.ERROR)
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder().setTitle("Dismiss 5 min").setOnClickListener {
                    ObdManager.dismissAlert()
                    invalidate()
                }.build()
            )
            .build()

    private fun item(title: String, bitmap: Bitmap): GridItem =
        GridItem.Builder()
            .setTitle(title)
            .setImage(CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build(), GridItem.IMAGE_TYPE_LARGE)
            .build()

    private fun gauge(title: String, sensor: Sensor, min: Float, max: Float, color: String, warnAbove: Float? = null, peak: Boolean = false): GridItem {
        val metric = ObdManager.isMetric.value
        val value = ObdManager[sensor]
        return item(title, GaugeRenderer.drawCircularGauge(
            value = value, min = min, max = max,
            unit = Units.label(sensor.quantity, metric),
            displayValue = Units.number(sensor.quantity, value, metric),
            label = title,
            accentColor = Color.parseColor(color),
            warningColor = Color.parseColor("#FF1744"),
            isWarning = warnAbove != null && value > warnAbove,
            peakValue = if (peak) ObdManager.peak(sensor) else null
        ))
    }

    private fun pan() = gauge("Trans Pan", Sensor.TRANS_PAN, 100f, 240f, "#FF9800", 215f, peak = true)
    private fun converter() = gauge("Converter", Sensor.TRANS_CONVERTER, 100f, 250f, "#FF5722", 225f, peak = true)
    private fun coolant() = gauge("Coolant", Sensor.COOLANT, 120f, 250f, "#E91E63", 220f, peak = true)
    private fun rpm() = gauge("Tachometer", Sensor.RPM, 0f, 6000f, "#D50000", 5200f)
    private fun battery() = gauge("Battery", Sensor.BATTERY, 10f, 16f, "#00E676")
    private fun load() = gauge("Engine Load", Sensor.LOAD, 0f, 100f, "#AB47BC")
    private fun fuel() = gauge("Fuel", Sensor.FUEL_LEVEL, 0f, 100f, "#26C6DA")
    private fun speed() = item("Speed", GaugeRenderer.drawHeroSpeedometer(
        speedMph = ObdManager[Sensor.SPEED], gear = ObdManager.currentGear.value,
        peakSpeedMph = ObdManager.peak(Sensor.SPEED), metric = ObdManager.isMetric.value
    ))
    private fun launch() = item("0-60", GaugeRenderer.drawLaunchTimerGauge(
        ObdManager.launchTime.value, ObdManager.launchState.value, ObdManager.bestLaunch.value
    ))
    private fun tilt() = Attitude.tilt.value.let { item("Pitch / Roll", GaugeRenderer.drawInclinometer(it.pitch, it.roll)) }
}

/** Everything that doesn't fit on the gauge screen's single button. */
class CarMenuScreen(carContext: CarContext, private val dashboard: DashboardScreen) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        val next = CarMode.values()[(dashboard.mode.ordinal + 1) % CarMode.values().size]
        list.addItem(row("Gauges: ${dashboard.mode.label}", "Switch to ${next.label}") {
            dashboard.mode = next
            screenManager.pop()
        })
        val towing = ObdManager.towMode.value
        list.addItem(row(if (towing) "End tow" else "Start tow", if (towing) "Saves the tow summary" else "Adds early heat warnings and logs the tow") {
            ObdManager.setTowMode(!towing)
            CarToast.makeText(carContext, if (towing) "Tow ended" else "Tow mode on", CarToast.LENGTH_SHORT).show()
            screenManager.pop()
        })
        list.addItem(row("Trouble codes", "Engine and transmission") { screenManager.push(CarCodesScreen(carContext)) })
        list.addItem(row("Digital garage", "Mileage and service") { screenManager.push(MaintenanceScreen(carContext)) })
        list.addItem(row("Reset peaks", null) {
            ObdManager.resetPeaks()
            screenManager.pop()
        })
        return ListTemplate.Builder().setTitle("Menu").setHeaderAction(Action.BACK).setSingleList(list.build()).build()
    }

    private fun row(title: String, text: String?, onClick: () -> Unit) =
        Row.Builder().setTitle(title).apply { text?.let { addText(it) } }.setOnClickListener(onClick).build()
}

/** Read-only on purpose: clearing codes belongs on the phone, parked. */
class CarCodesScreen(carContext: CarContext) : Screen(carContext) {
    private var loading = true
    private var codes: List<TroubleCode> = emptyList()
    private var message = "No engine or transmission codes"

    init {
        lifecycleScope.launch {
            try {
                codes = ObdManager.readDiagnostics().codes
            } catch (e: IOException) {
                message = e.message ?: "Could not read codes"
            }
            loading = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val builder = ListTemplate.Builder().setTitle("Trouble codes").setHeaderAction(Action.BACK)
        if (loading) return builder.setLoading(true).build()
        val list = ItemList.Builder().setNoItemsMessage(message)
        codes.take(6).forEach {
            list.addItem(Row.Builder().setTitle("${it.code} (${it.status.label})").addText(it.description).build())
        }
        return builder.setSingleList(list.build()).build()
    }
}

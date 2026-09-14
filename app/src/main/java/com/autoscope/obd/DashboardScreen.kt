package com.autoscope.obd

import android.graphics.Color
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.*
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DashboardScreen(carContext: CarContext) : Screen(carContext) {

    private var viewMode = 0 // 0: Towing & Drivetrain, 1: TRD Sport / Track, 2: Overland / Trail

    private var speedVal = 0f
    private var rpmVal = 650f
    private var transPanVal = 185f
    private var transTCVal = 192f
    private var coolantVal = 194f
    private var loadVal = 25f
    private var batteryVal = 14.1f
    private var fuelVal = 75f
    private var gearText = "1st"

    private var peakPan = 185f
    private var peakTC = 192f
    private var peakClt = 194f
    private var peakSpeed = 0f

    private var warningActive = false
    private var warningText = ""

    private var launchTimer = 0.0f
    private var launchState = "ARMED"
    private var bestLaunch: Float? = null

    init {
        val scope = CoroutineScope(Dispatchers.Main)
        scope.launch { ObdManager.speedFloat.collect { speedVal = it; invalidate() } }
        scope.launch { ObdManager.rpmFloat.collect { rpmVal = it; invalidate() } }
        scope.launch { ObdManager.transPanFloat.collect { transPanVal = it; invalidate() } }
        scope.launch { ObdManager.transTCFloat.collect { transTCVal = it; invalidate() } }
        scope.launch { ObdManager.coolantFloat.collect { coolantVal = it; invalidate() } }
        scope.launch { ObdManager.loadFloat.collect { loadVal = it; invalidate() } }
        scope.launch { ObdManager.batteryFloat.collect { batteryVal = it; invalidate() } }
        scope.launch { ObdManager.fuelFloat.collect { fuelVal = it; invalidate() } }
        scope.launch { ObdManager.currentGear.collect { gearText = it; invalidate() } }

        scope.launch { ObdManager.peakTransPan.collect { peakPan = it; invalidate() } }
        scope.launch { ObdManager.peakTransTC.collect { peakTC = it; invalidate() } }
        scope.launch { ObdManager.peakCoolant.collect { peakClt = it; invalidate() } }
        scope.launch { ObdManager.peakSpeed.collect { peakSpeed = it; invalidate() } }

        scope.launch { ObdManager.warningActive.collect { warningActive = it; invalidate() } }
        scope.launch { ObdManager.warningText.collect { warningText = it; invalidate() } }

        scope.launch { ObdManager.zeroToSixtyTimer.collect { launchTimer = it; invalidate() } }
        scope.launch { ObdManager.zeroToSixtyState.collect { launchState = it; invalidate() } }
        scope.launch { ObdManager.bestZeroToSixty.collect { bestLaunch = it; invalidate() } }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        // 1. HERO Speedometer (Prominent center cluster dial)
        val bmpHeroSpeed = GaugeRenderer.drawHeroSpeedometer(
            speedMph = speedVal,
            gear = gearText,
            rpm = rpmVal,
            peakSpeedMph = peakSpeed,
            isWarning = warningActive
        )
        val iconHeroSpeed = CarIcon.Builder(IconCompat.createWithBitmap(bmpHeroSpeed)).build()

        // 2. Trans Pan Gauge
        val bmpPan = GaugeRenderer.drawCircularGauge(
            value = transPanVal,
            min = 100f,
            max = 240f,
            unit = "°F",
            displayValue = "${transPanVal.toInt()}",
            label = "Trans Pan",
            accentColor = Color.parseColor("#FF9800"),
            warningColor = Color.parseColor("#FF1744"),
            isWarning = transPanVal > 215f,
            peakValue = peakPan
        )
        val iconPan = CarIcon.Builder(IconCompat.createWithBitmap(bmpPan)).build()

        // 3. Torque Converter Gauge
        val bmpTC = GaugeRenderer.drawCircularGauge(
            value = transTCVal,
            min = 100f,
            max = 250f,
            unit = "°F",
            displayValue = "${transTCVal.toInt()}",
            label = "Converter",
            accentColor = Color.parseColor("#FF5722"),
            warningColor = Color.parseColor("#FF1744"),
            isWarning = transTCVal > 225f,
            peakValue = peakTC
        )
        val iconTC = CarIcon.Builder(IconCompat.createWithBitmap(bmpTC)).build()

        // 4. Coolant Gauge
        val bmpCoolant = GaugeRenderer.drawCircularGauge(
            value = coolantVal,
            min = 120f,
            max = 250f,
            unit = "°F",
            displayValue = "${coolantVal.toInt()}",
            label = "Coolant",
            accentColor = Color.parseColor("#E91E63"),
            warningColor = Color.parseColor("#FF1744"),
            isWarning = coolantVal > 220f,
            peakValue = peakClt
        )
        val iconCoolant = CarIcon.Builder(IconCompat.createWithBitmap(bmpCoolant)).build()

        // 5. Tachometer Gauge
        val bmpRpm = GaugeRenderer.drawCircularGauge(
            value = rpmVal,
            min = 0f,
            max = 6000f,
            unit = "RPM",
            displayValue = String.format("%,d", rpmVal.toInt()),
            label = "Tachometer",
            accentColor = Color.parseColor("#D50000"),
            warningColor = Color.parseColor("#FF1744"),
            isWarning = rpmVal > 5200f
        )
        val iconRpm = CarIcon.Builder(IconCompat.createWithBitmap(bmpRpm)).build()

        // 6. Battery / Alternator Gauge
        val bmpBattery = GaugeRenderer.drawCircularGauge(
            value = batteryVal,
            min = 10f,
            max = 16f,
            unit = "Volts",
            displayValue = String.format("%.1f", batteryVal),
            label = "Battery",
            accentColor = Color.parseColor("#00E676")
        )
        val iconBattery = CarIcon.Builder(IconCompat.createWithBitmap(bmpBattery)).build()

        // 7. Engine Load Gauge
        val bmpLoad = GaugeRenderer.drawCircularGauge(
            value = loadVal,
            min = 0f,
            max = 100f,
            unit = "%",
            displayValue = "${loadVal.toInt()}",
            label = "Engine Load",
            accentColor = Color.parseColor("#AB47BC")
        )
        val iconLoad = CarIcon.Builder(IconCompat.createWithBitmap(bmpLoad)).build()

        // 8. Fuel Level Gauge
        val bmpFuel = GaugeRenderer.drawCircularGauge(
            value = fuelVal,
            min = 0f,
            max = 100f,
            unit = "%",
            displayValue = "${fuelVal.toInt()}",
            label = "Fuel Tank",
            accentColor = Color.parseColor("#26C6DA")
        )
        val iconFuel = CarIcon.Builder(IconCompat.createWithBitmap(bmpFuel)).build()

        // 9. 0-60 MPH Launch Timer Gauge
        val bmpLaunch = GaugeRenderer.drawLaunchTimerGauge(
            timeSec = launchTimer,
            stateText = launchState,
            bestTimeSec = bestLaunch
        )
        val iconLaunch = CarIcon.Builder(IconCompat.createWithBitmap(bmpLaunch)).build()

        when (viewMode) {
            0 -> {
                // Symmetrical Towing & Drivetrain Mode
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${transPanVal.toInt()}°F (Max: ${peakPan.toInt()}°)")
                        .setText("Trans Pan")
                        .setImage(iconPan, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${speedVal.toInt()} MPH")
                        .setText("Gear: $gearText")
                        .setImage(iconHeroSpeed, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${transTCVal.toInt()}°F (Max: ${peakTC.toInt()}°)")
                        .setText("Converter Outlet")
                        .setImage(iconTC, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${coolantVal.toInt()}°F (Max: ${peakClt.toInt()}°)")
                        .setText("Engine Coolant")
                        .setImage(iconCoolant, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(String.format("%,d RPM", rpmVal.toInt()))
                        .setText("Tachometer")
                        .setImage(iconRpm, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(String.format("%.1f V", batteryVal))
                        .setText("Alternator")
                        .setImage(iconBattery, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
            }
            1 -> {
                // TRD Sport & Track Mode
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(String.format("%.2fs", launchTimer))
                        .setText(launchState)
                        .setImage(iconLaunch, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${speedVal.toInt()} MPH")
                        .setText("Peak: ${peakSpeed.toInt()} MPH")
                        .setImage(iconHeroSpeed, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${loadVal.toInt()}%")
                        .setText("Engine Load")
                        .setImage(iconLoad, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${transPanVal.toInt()}°F")
                        .setText("Trans Fluid")
                        .setImage(iconPan, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(String.format("%,d RPM", rpmVal.toInt()))
                        .setText("Tachometer")
                        .setImage(iconRpm, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(String.format("%.1f V", batteryVal))
                        .setText("Electrical")
                        .setImage(iconBattery, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
            }
            else -> {
                // Overland & Trail Mode
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${coolantVal.toInt()}°F")
                        .setText("Coolant Temp")
                        .setImage(iconCoolant, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${speedVal.toInt()} MPH")
                        .setText("Gear: $gearText")
                        .setImage(iconHeroSpeed, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${fuelVal.toInt()}%")
                        .setText("Fuel Range")
                        .setImage(iconFuel, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${transPanVal.toInt()}°F")
                        .setText("Trans Pan")
                        .setImage(iconPan, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle("${transTCVal.toInt()}°F")
                        .setText("Converter Outlet")
                        .setImage(iconTC, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(String.format("%.1f V", batteryVal))
                        .setText("Battery")
                        .setImage(iconBattery, GridItem.IMAGE_TYPE_LARGE)
                        .build()
                )
            }
        }

        val modeLabel = when (viewMode) {
            0 -> "Mode: Towing & Drivetrain"
            1 -> "Mode: TRD Sport / 0-60"
            else -> "Mode: Overland / Trail"
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(modeLabel)
                    .setOnClickListener {
                        viewMode = (viewMode + 1) % 3
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Reset Peaks")
                    .setOnClickListener {
                        ObdManager.resetPeaks()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Garage")
                    .setOnClickListener {
                        screenManager.push(MaintenanceScreen(carContext))
                    }
                    .build()
            )
            .build()

        if (warningActive) {
            return MessageTemplate.Builder(warningText)
                .setTitle("⚠️ VEHICLE WARNING")
                .setIcon(CarIcon.ERROR)
                .setHeaderAction(Action.APP_ICON)
                .addAction(
                    Action.Builder()
                        .setTitle("Dismiss")
                        .setOnClickListener {
                             // We don't have a way to easily dismiss the backend warning without fixing the temp, 
                             // but we can just let it clear itself when temps drop.
                        }
                        .build()
                )
                .build()
        }

        val title = when (viewMode) {
            0 -> "Tundra Cockpit • Towing & Drivetrain"
            1 -> "Tundra Cockpit • TRD Sport & Track"
            else -> "Tundra Cockpit • Overland & Trail"
        }

        return GridTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actionStrip)
            .setSingleList(listBuilder.build())
            .build()
    }
}

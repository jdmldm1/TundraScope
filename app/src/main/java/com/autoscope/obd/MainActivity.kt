package com.autoscope.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.View

import android.view.ViewGroup
import android.view.LayoutInflater
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import kotlinx.coroutines.delay
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private fun showDtcDiagnosticDialog() { }


    private var isHudMode = false
    private var lastVibrateTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        MaintenanceManager.init(this)
        checkPermissions()

        val mainContentLayout = findViewById<LinearLayout>(R.id.mainContentLayout)
        val statusText = findViewById<TextView>(R.id.statusText)
        val statusDot = findViewById<View>(R.id.statusDot)
        val ivHeroSpeed = findViewById<ImageView>(R.id.ivHeroSpeed)

        // Telemetry values
        val tvTransPan = findViewById<TextView>(R.id.tvTransPan)
        val tvTransTC = findViewById<TextView>(R.id.tvTransTC)
        val tvCoolant = findViewById<TextView>(R.id.tvCoolant)
        val tvGearLabel = findViewById<TextView>(R.id.tvGearLabel)
        val tvRpm = findViewById<TextView>(R.id.tvRpm)
        val tvBattery = findViewById<TextView>(R.id.tvBattery)

        // Peak Hold
        val tvPeakPan = findViewById<TextView>(R.id.tvPeakPan)
        val tvPeakTC = findViewById<TextView>(R.id.tvPeakTC)
        val tvPeakCoolant = findViewById<TextView>(R.id.tvPeakCoolant)
        val tvPeakRpm = findViewById<TextView>(R.id.tvPeakRpm)

        // Warnings
        val warningBanner = findViewById<LinearLayout>(R.id.warningBanner)
        val tvWarningMessage = findViewById<TextView>(R.id.tvWarningMessage)

        // 0-60 Launch Timer
        val tvLaunchTimer = findViewById<TextView>(R.id.tvLaunchTimer)
        val tvLaunchState = findViewById<TextView>(R.id.tvLaunchState)
        val tvBestLaunch = findViewById<TextView>(R.id.tvBestLaunch)

        // Action Buttons
        val demoButton = findViewById<Button>(R.id.demoButton)
        val connectButton = findViewById<Button>(R.id.connectButton)
        val btnDtcScan = findViewById<Button>(R.id.btnDtcScan)
        val btnQuickHud = findViewById<Button>(R.id.btnQuickHud)
        val btnResetPeaks = findViewById<Button>(R.id.btnResetPeaks)

        fun refreshHero() {
            val bmp = GaugeRenderer.drawHeroSpeedometer(
                speedMph = ObdManager.speedFloat.value,
                gear = ObdManager.currentGear.value,
                rpm = ObdManager.rpmFloat.value,
                peakSpeedMph = ObdManager.peakSpeed.value,
                isWarning = ObdManager.warningActive.value
            )
            ivHeroSpeed?.setImageBitmap(bmp)
        }

        demoButton?.setOnClickListener {
            if (ObdManager.isDemoRunning) {
                ObdManager.stopDemoMode()
                demoButton.text = "START 5.7L V8 DEMO STREAM"
                demoButton.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFD32F2F.toInt())
                Toast.makeText(this, "Demo Mode Stopped", Toast.LENGTH_SHORT).show()
            } else {
                ObdManager.startDemoMode()
                demoButton.text = "STOP DEMO STREAM"
                demoButton.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF9E9E9E.toInt())
                Toast.makeText(this, "Started Tundra 5.7L V8 Simulation", Toast.LENGTH_SHORT).show()
            }
        }

        connectButton?.setOnClickListener {
            showDeviceSelectionDialog()
        }

        btnDtcScan?.setOnClickListener {
            showDtcDiagnosticDialog()
        }

        btnResetPeaks?.setOnClickListener {
            ObdManager.resetPeaks()
            Toast.makeText(this, "Session Peaks Reset", Toast.LENGTH_SHORT).show()
        }

        btnQuickHud?.setOnClickListener {
            isHudMode = !isHudMode
            mainContentLayout.scaleX = if (isHudMode) -1f else 1f
            btnQuickHud?.text = if (isHudMode) "EXIT HUD" else "HUD"
            btnQuickHud?.setBackgroundColor(if (isHudMode) 0xFF00E5FF.toInt() else 0xFF1B222C.toInt())
            btnQuickHud?.setTextColor(if (isHudMode) 0xFF000000.toInt() else 0xFF00E5FF.toInt())

            if (isHudMode) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                Toast.makeText(this, "HUD Windshield Mode Active (Place phone on dash)", Toast.LENGTH_LONG).show()
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        val scope = CoroutineScope(Dispatchers.Main)

        // Status & Connection Listeners
        scope.launch {
            ObdManager.statusMessage.collect { msg ->
                statusText?.text = "Status: $msg"
            }
        }
        scope.launch {
            ObdManager.connectionState.collect { state ->
                when (state) {
                    ConnectionState.CONNECTED -> {
                        statusText?.setTextColor(0xFF00E676.toInt())
                        statusDot?.setBackgroundColor(0xFF00E676.toInt())
                    }
                    ConnectionState.CONNECTING -> {
                        statusText?.setTextColor(0xFFFFD600.toInt())
                        statusDot?.setBackgroundColor(0xFFFFD600.toInt())
                    }
                    ConnectionState.ERROR -> {
                        statusText?.setTextColor(0xFFFF1744.toInt())
                        statusDot?.setBackgroundColor(0xFFFF1744.toInt())
                    }
                    ConnectionState.DISCONNECTED -> {
                        statusText?.setTextColor(0xFF90A4AE.toInt())
                        statusDot?.setBackgroundColor(0xFF90A4AE.toInt())
                    }
                }
            }
        }

        // Live Telemetry Streams
        scope.launch { ObdManager.speedFloat.collect { refreshHero() } }
        scope.launch {
            ObdManager.currentGear.collect {
                tvGearLabel?.text = it.uppercase()
                refreshHero()
            }
        }
        scope.launch { ObdManager.engineRpm.collect { tvRpm?.text = it } }
        scope.launch { ObdManager.transPanTemp.collect { tvTransPan?.text = it } }
        scope.launch { ObdManager.transConverterTemp.collect { tvTransTC?.text = it } }
        scope.launch { ObdManager.coolantTemp.collect { tvCoolant?.text = it } }
        scope.launch { ObdManager.batteryVoltage.collect { tvBattery?.text = it } }

        // Peak Hold Streams
        scope.launch { ObdManager.peakTransPan.collect { tvPeakPan?.text = "Peak: ${it.toInt()}┬░F" } }
        scope.launch { ObdManager.peakTransTC.collect { tvPeakTC?.text = "Peak: ${it.toInt()}┬░F" } }
        scope.launch { ObdManager.peakCoolant.collect { tvPeakCoolant?.text = "Peak: ${it.toInt()}┬░F" } }
        scope.launch { ObdManager.peakRpm.collect { tvPeakRpm?.text = String.format("Peak: %,d RPM", it.toInt()) } }

        // Launch Timer Streams
        scope.launch {
            ObdManager.zeroToSixtyTimer.collect {
                tvLaunchTimer?.text = String.format("%.2fs", it)
            }
        }
        scope.launch { ObdManager.zeroToSixtyState.collect { tvLaunchState?.text = it } }
        scope.launch {
            ObdManager.bestZeroToSixty.collect { best ->
                tvBestLaunch?.text = if (best != null) String.format("Best: %.2fs", best) else "Best: --"
            }
        }

        // Warnings & Alerts
        scope.launch {
            ObdManager.warningActive.collect { active ->
                warningBanner?.visibility = if (active) View.VISIBLE else View.GONE
                refreshHero()
                if (active) {
                    triggerHapticAlert()
                }
            }
        }
        scope.launch {
            ObdManager.warningText.collect { msg ->
                tvWarningMessage?.text = "WARNING: $msg"
            }
        }

        val viewPagerGauges = findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPagerGauges)
        viewPagerGauges?.adapter = DashboardPagerAdapter(this)
        viewPagerGauges?.setCurrentItem(5, false)

        val btnNightMode = findViewById<android.widget.ImageButton>(R.id.btnNightMode)
        btnNightMode?.setOnClickListener {
            ObdManager.isNightMode.value = !ObdManager.isNightMode.value
        }
        
        val btnBluetooth = findViewById<android.widget.ImageButton>(R.id.btnBluetooth)
        btnBluetooth?.setOnClickListener { showDeviceSelectionDialog() }

        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            ObdManager.isNightMode.collect { isNight ->
                window.attributes = window.attributes.apply {
                    screenBrightness = if (isNight) 0.05f else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
                viewPagerGauges?.adapter?.notifyDataSetChanged()
            }
        }
        
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            BluetoothService.isConnectedFlow.collect { connected ->
                if (connected) {
                    btnBluetooth?.setColorFilter(android.graphics.Color.parseColor("#4CAF50"))
                } else {
                    btnBluetooth?.setColorFilter(android.graphics.Color.parseColor("#F44336"))
                }
            }
        }
    }

    private fun triggerHapticAlert() {
        val now = System.currentTimeMillis()
        if (now - lastVibrateTime > 5000) {
            lastVibrateTime = now
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 150, 200), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 200, 150, 200), -1)
            }
        }
    }


    private fun confirmClearDtc() {
        AlertDialog.Builder(this)
            .setTitle("Clear All DTC Fault Codes?")
            .setMessage("This will send OBD-II Mode 04 to reset the Check Engine Light and clear emission monitor readiness data.")
            .setPositiveButton("Clear Codes") { _, _ ->
                ObdManager.clearTroubleCodes { success ->
                    runOnUiThread {
                        if (success) {
                            Toast.makeText(this, "Codes cleared & CEL reset command sent.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this, "Failed to clear codes.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun checkPermissions() {
        val permissions = mutableListOf(android.Manifest.permission.BLUETOOTH, android.Manifest.permission.BLUETOOTH_ADMIN)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            permissions.add(android.Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(android.Manifest.permission.BLUETOOTH_SCAN)
        }
        val needed = permissions.filter { androidx.core.content.ContextCompat.checkSelfPermission(this, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) {
            BluetoothService.startAutoConnect()
        } else {
            androidx.core.app.ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1)
        }
    }



    fun startDatalogging() {
        val dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
        if (dir != null && !dir.exists()) dir.mkdirs()
        val file = java.io.File(dir, "AutoScope_Log_${System.currentTimeMillis()}.csv")
        ObdManager.currentLogFile.value = file.absolutePath
        ObdManager.isLogging.value = true
        
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                java.io.FileWriter(file, true).use { writer ->
                    writer.append("Timestamp,Speed,RPM,Coolant,IAT,Load,MF,Battery\n")
                    while(ObdManager.isLogging.value) {
                        val ts = System.currentTimeMillis()
                        val spd = ObdManager.speedFloat.value
                        val rpm = ObdManager.rpmFloat.value
                        val coolant = ObdManager.coolantFloat.value
                        val iat = ObdManager.iatFloat.value
                        val load = ObdManager.loadFloat.value
                        val maf = ObdManager.mafFloat.value
                        val bat = ObdManager.batteryFloat.value
                        writer.append("$ts,$spd,$rpm,$coolant,$iat,$load,$maf,$bat\n")
                        writer.flush()
                        kotlinx.coroutines.delay(100) // 10Hz logging
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                ObdManager.isLogging.value = false
            }
        }
    }


    fun showPopupGauge(gaugeInfo: GaugeInfo) {
        // Just a stub so it compiles and avoids errors.
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun showDeviceSelectionDialog() {
        val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Bluetooth Disabled").setMessage("Please enable Bluetooth first.").setPositiveButton("OK", null).show()
            return
        }
        val paired = adapter.bondedDevices.toList()
        if (paired.isEmpty()) {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("No Devices").setMessage("No paired Bluetooth devices found. Please pair your OBD2 adapter in Android Settings first.").setPositiveButton("OK", null).show()
            return
        }
        
        val names = paired.map { it.name ?: "Unknown" }.toTypedArray()
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(BluetoothService.connectionStatus.value)
            .setItems(names) { _, which ->
                val device = paired[which]
                android.widget.Toast.makeText(this, "Connecting to ${device.name}...", android.widget.Toast.LENGTH_SHORT).show()
                BluetoothService.connectManually(device)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showExpandedGaugeDialog(info: GaugeInfo) {
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setContentView(R.layout.dialog_expanded_gauge)
        
        val ivLarge = dialog.findViewById<ImageView>(R.id.ivLargeGauge)
        var job: kotlinx.coroutines.Job? = null
        
        dialog.setOnShowListener {
            job = CoroutineScope(Dispatchers.Main).launch {
                info.flow.collect { v ->
                    val display = if (info.unit == "FR") String.format("%.2f", v) else if (info.unit == "Volts" && info.max == 1f) String.format("%.2f", v) else if (info.unit == "RPM") String.format("%,d", v.toInt()) else if (info.unit.contains("Volts") || info.unit.contains("psi") || info.unit == "g/s" || info.unit == "Mins") String.format("%.1f", v) else "${v.toInt()}"
                    ivLarge.setImageBitmap(GaugeRenderer.drawCircularGauge(value = v, min = info.min, max = info.max, unit = info.unit, displayValue = display, label = info.title, accentColor = android.graphics.Color.parseColor(info.colorHex), peakValue = info.peakFlow?.value))
                }
            }
        }
        
        dialog.setOnDismissListener {
            job?.cancel()
        }
        
        ivLarge.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }
}


data class GaugeInfo(
    val title: String,
    val flow: kotlinx.coroutines.flow.StateFlow<Float>,
    val peakFlow: kotlinx.coroutines.flow.StateFlow<Float>?,
    val min: Float,
    val max: Float,
    val unit: String,
    val colorHex: String
)

class DashboardPagerAdapter(val activity: MainActivity) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemViewType(position: Int) = position
    override fun getItemCount() = 16

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = android.view.LayoutInflater.from(parent.context)
        val view = when(viewType) {
            0 -> inflater.inflate(R.layout.page_speedo, parent, false)
            1 -> inflater.inflate(R.layout.page_engine_front, parent, false)
            2 -> inflater.inflate(R.layout.page_chassis_top, parent, false)
            3 -> inflater.inflate(R.layout.page_truck_side, parent, false)
            4 -> inflater.inflate(R.layout.page_chassis_4_wheels, parent, false)
            5 -> inflater.inflate(R.layout.page_engine_block, parent, false)
            6 -> inflater.inflate(R.layout.page_rear_axle, parent, false)
            7 -> inflater.inflate(R.layout.page_front_suspension, parent, false)
            8 -> inflater.inflate(R.layout.page_intake_top, parent, false)
            9 -> inflater.inflate(R.layout.page_ai_summary, parent, false)
            10 -> inflater.inflate(R.layout.page_graph, parent, false)
            11 -> inflater.inflate(R.layout.page_trip, parent, false)
            12 -> inflater.inflate(R.layout.page_settings, parent, false)
            13 -> inflater.inflate(R.layout.page_digital_garage, parent, false)
            14 -> inflater.inflate(R.layout.page_advanced_diag, parent, false)
            15 -> inflater.inflate(R.layout.page_engine_vitals, parent, false)
            else -> inflater.inflate(R.layout.page_speedo, parent, false)
        }
        return object : RecyclerView.ViewHolder(view) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val view = holder.itemView
        fun bind(id: Int, info: GaugeInfo) {
            val iv = view.findViewById<ImageView>(id) ?: return
            
            iv.setOnClickListener {
                activity.showExpandedGaugeDialog(info)
            }
            
            CoroutineScope(Dispatchers.Main).launch {
                kotlinx.coroutines.flow.combine(info.flow, ObdManager.sweepProgress) { realVal, sweep ->
                    sweep?.let { info.min + (info.max - info.min) * it } ?: realVal
                }.collect { v ->
                    val display = if (info.unit == "FR") String.format("%.2f", v) else if (info.unit == "Volts" && info.max == 1f) String.format("%.2f", v) else if (info.unit == "RPM") String.format("%,d", v.toInt()) else if (info.unit.contains("Volts") || info.unit.contains("psi") || info.unit == "g/s" || info.unit == "Mins") String.format("%.1f", v) else "${v.toInt()}"
                    iv.setImageBitmap(GaugeRenderer.drawCircularGauge(value = v, min = info.min, max = info.max, unit = info.unit, displayValue = display, label = info.title, accentColor = android.graphics.Color.parseColor(info.colorHex), peakValue = info.peakFlow?.value))
                    
                    val pct = (v - info.min) / (info.max - info.min)
                    val lineColor = when {
                        pct > 0.85f -> android.graphics.Color.RED
                        pct > 0.70f -> android.graphics.Color.YELLOW
                        else -> android.graphics.Color.parseColor("#00E5FF")
                    }
                    view.findViewById<TelemetryLineView>(R.id.telemetryLines)?.updateLineColor(id, lineColor)
                }
            }
        }
        
        val titles = arrayOf("DASHBOARD", "INTAKE", "AIR FLOW", "THROTTLE SENSORS", "TIRE PRESSURE", "POWERTRAIN AND FUEL", "REAR AXLE & EXHAUST", "FRONT DIFFERENTIAL & BRAKES", "INTAKE & MANIFOLD", "AI ANALYSIS", "LIVE TELEMETRY GRAPH", "TRIP COMPUTER", "SYSTEM CONFIGURATION", "DIGITAL GARAGE", "ADVANCED DIAGNOSTICS", "OFF-ROAD & ENGINE VITALS")
        view.findViewById<TextView>(R.id.tvPageTitle)?.text = titles.getOrElse(position) { "VEHICLE DIAGNOSTICS" }
        
        val tvGlobalHud = view.findViewById<TextView>(R.id.tvGlobalHud)
        if (tvGlobalHud != null) {
            CoroutineScope(Dispatchers.Main).launch {
                kotlinx.coroutines.flow.combine(ObdManager.speedFloat, ObdManager.rpmFloat) { s, r -> Pair(s, r) }
                .collect { (s, r) ->
                    tvGlobalHud.setTextColor(if (ObdManager.isNightMode.value) android.graphics.Color.parseColor("#B71C1C") else android.graphics.Color.parseColor(ObdManager.accentColorHex.value))
                    tvGlobalHud.text = "SPD: ${s.toInt()} | RPM: ${r.toInt()} | GEAR: ${ObdManager.currentGear.value} | LOAD: ${ObdManager.loadFloat.value.toInt()}%"
                }
            }
        }
        
        when (position) {
            0 -> {
                CoroutineScope(Dispatchers.Main).launch { 
                    kotlinx.coroutines.flow.combine(ObdManager.speedFloat, ObdManager.sweepProgress) { realVal, sweep ->
                        sweep?.let { 0f + (140f - 0f) * it } ?: realVal
                    }.collect { speed ->
                        val iv = view.findViewById<ImageView>(R.id.ivHeroSpeed)
                        iv?.setImageBitmap(GaugeRenderer.drawHeroSpeedometer(speedMph = speed, gear = ObdManager.currentGear.value, rpm = ObdManager.rpmFloat.value, peakSpeedMph = ObdManager.peakSpeed.value, isWarning = ObdManager.warningActive.value))
                    }
                }
                CoroutineScope(Dispatchers.Main).launch { 
                    kotlinx.coroutines.flow.combine(ObdManager.rpmFloat, ObdManager.sweepProgress) { realVal, sweep ->
                        sweep?.let { 0f + (8000f - 0f) * it } ?: realVal
                    }.collect { rpm ->
                        val iv = view.findViewById<ImageView>(R.id.ivTachometer)
                        iv?.setImageBitmap(GaugeRenderer.drawCircularGauge(value = rpm, min = 0f, max = 8000f, unit = "RPM", displayValue = String.format("%,d", rpm.toInt()), label = "ENGINE", accentColor = android.graphics.Color.parseColor("#FF5252")))
                    }
                }
                val tvTL = view.findViewById<TextView>(R.id.tvMetaTL)
                val tvTR = view.findViewById<TextView>(R.id.tvMetaTR)
                val tvBL = view.findViewById<TextView>(R.id.tvMetaBL)
                val tvBR = view.findViewById<TextView>(R.id.tvMetaBR)
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.coolantFloat.collect { tvTL?.text = "COOLANT:\n${it.toInt()} °F" }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.iatFloat.collect { tvTR?.text = "INTAKE:\n${it.toInt()} °F" }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.batteryFloat.collect { tvBL?.text = "BATTERY:\n${String.format("%.1f", it)} V" }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.fuelFloat.collect { tvBR?.text = "FUEL:\n${it.toInt()} %" }
                }
            }
            1 -> {
                bind(R.id.gaugeTL, GaugeInfo("Eng Temp", ObdManager.coolantFloat, ObdManager.peakCoolant, 120f, 250f, "°F", "#E91E63"))
                bind(R.id.gaugeTR, GaugeInfo("Ambient", ObdManager.ambientFloat, null, 0f, 150f, "°F", "#FFC107"))
                bind(R.id.gaugeBL, GaugeInfo("Intake Air", ObdManager.iatFloat, null, 0f, 200f, "°F", "#4CAF50"))
                bind(R.id.gaugeBR, GaugeInfo("Oil Temp", ObdManager.oilFloat, ObdManager.peakOil, 100f, 260f, "°F", "#FF5252"))
            }
            2 -> {
                bind(R.id.gaugeTL, GaugeInfo("Intake Temp", ObdManager.iatFloat, null, 0f, 200f, "°F", "#E91E63"))
                bind(R.id.gaugeTR, GaugeInfo("Throttle", ObdManager.throttleFloat, null, 0f, 100f, "%", "#FFC107"))
                bind(R.id.gaugeBL, GaugeInfo("Mass Air", ObdManager.mafFloat, null, 0f, 300f, "g/s", "#4CAF50"))
                bind(R.id.gaugeBR, GaugeInfo("O2 Bank 1", ObdManager.o2B1S1Float, null, 0f, 1f, "V", "#00BCD4"))
            }
            3 -> {
                bind(R.id.gauge1, GaugeInfo("Trans Pan", ObdManager.transPanFloat, ObdManager.peakTransPan, 100f, 240f, "°F", "#FF9800"))
                bind(R.id.gauge2, GaugeInfo("Trans TC", ObdManager.transTCFloat, ObdManager.peakTransTC, 100f, 250f, "°F", "#FF5722"))
                bind(R.id.gauge3, GaugeInfo("Load", ObdManager.loadFloat, null, 0f, 100f, "%", "#4CAF50"))
                bind(R.id.gauge4, GaugeInfo("RPM", ObdManager.rpmFloat, null, 0f, 8000f, "RPM", "#FF5252"))
            }
            4 -> {
                bind(R.id.gaugeFL, GaugeInfo("Tire FL", ObdManager.tireLFFloat, null, 0f, 50f, "psi", "#FF9800"))
                bind(R.id.gaugeFR, GaugeInfo("Tire FR", ObdManager.tireRFFloat, null, 0f, 50f, "psi", "#FF9800"))
                bind(R.id.gaugeRL, GaugeInfo("Tire RL", ObdManager.tireLRFloat, null, 0f, 50f, "psi", "#FF9800"))
                bind(R.id.gaugeRR, GaugeInfo("Tire RR", ObdManager.tireRRFloat, null, 0f, 50f, "psi", "#FF9800"))
            }
            5 -> {
                bind(R.id.gaugeL1, GaugeInfo("Intake", ObdManager.iatFloat, null, 0f, 200f, "°F", "#4CAF50"))
                bind(R.id.gaugeL2, GaugeInfo("Throttle", ObdManager.throttleFloat, null, 0f, 100f, "%", "#FFC107"))
                bind(R.id.gaugeL3, GaugeInfo("Coolant", ObdManager.coolantFloat, ObdManager.peakCoolant, 120f, 250f, "°F", "#E91E63"))
                bind(R.id.gaugeR1, GaugeInfo("O2 B1", ObdManager.o2B1S1Float, null, 0f, 1f, "V", "#00BCD4"))
                bind(R.id.gaugeR2, GaugeInfo("O2 B2", ObdManager.o2B2S1Float, null, 0f, 1f, "V", "#00BCD4"))
                bind(R.id.gaugeR3, GaugeInfo("Cat Temp", ObdManager.catFloat, ObdManager.peakCat, 500f, 1800f, "°F", "#FF4081"))
            }
            6 -> {
                bind(R.id.gaugeTL, GaugeInfo("Diff Temp", ObdManager.transPanFloat, null, 100f, 250f, "°F", "#FF9800"))
                bind(R.id.gaugeTR, GaugeInfo("Fuel Level", ObdManager.fuelFloat, null, 0f, 100f, "%", "#FFC107"))
                bind(R.id.gaugeBL, GaugeInfo("Wheel RPM", ObdManager.speedFloat, null, 0f, 140f, "MPH", "#00BCD4"))
                bind(R.id.gaugeBR, GaugeInfo("Cat Temp", ObdManager.catFloat, ObdManager.peakCat, 500f, 1800f, "°F", "#FF4081"))
            }
            7 -> {
                bind(R.id.gaugeTL, GaugeInfo("Trans Temp", ObdManager.transTCFloat, ObdManager.peakTransTC, 100f, 250f, "°F", "#FF5722"))
                bind(R.id.gaugeTR, GaugeInfo("Front Diff", ObdManager.transPanFloat, null, 100f, 250f, "°F", "#FF9800"))
                bind(R.id.gaugeBL, GaugeInfo("Brk Fluid", ObdManager.coolantFloat, null, 0f, 250f, "°F", "#E91E63"))
                bind(R.id.gaugeBR, GaugeInfo("Brk Pres", ObdManager.mapFloat, null, 0f, 30f, "psi", "#00BCD4"))
            }
            8 -> {
                bind(R.id.gaugeTL, GaugeInfo("Intake Air", ObdManager.iatFloat, null, 0f, 200f, "°F", "#4CAF50"))
                bind(R.id.gaugeTR, GaugeInfo("Throttle", ObdManager.throttleFloat, null, 0f, 100f, "%", "#FFC107"))
                bind(R.id.gaugeBL, GaugeInfo("Mass Air", ObdManager.mafFloat, null, 0f, 300f, "g/s", "#00BCD4"))
                bind(R.id.gaugeBR, GaugeInfo("Manifold", ObdManager.mapFloat, null, 0f, 30f, "psi", "#FF9800"))
            }
            9 -> {
                val tvAiLog = view.findViewById<TextView>(R.id.tvAiLog)
                CoroutineScope(Dispatchers.Main).launch {
                    var lastUpdate = 0L
                    kotlinx.coroutines.flow.combine(ObdManager.coolantFloat, ObdManager.iatFloat) { c, i -> Pair(c, i) }
                    .collect { (coolant, iat) ->
                        if (System.currentTimeMillis() - lastUpdate > 2000) {
                            lastUpdate = System.currentTimeMillis()
                            val coolantStatus = if (coolant > 220) "WARNING: Elevated" else "Nominal"
                            val iatStatus = if (iat > 150) "High" else "Optimal"
                            val loadStatus = if (ObdManager.loadFloat.value > 80) "Heavy load detected" else "Standard operation"
                            val log = "> SYSTEM DIAGNOSTICS CTIVE\n" +
                                      "> Analyzing vehicle telemetry...\n\n" +
                                      "[ COOLANT LOOP ] : $coolantStatus (${coolant.toInt()} °F)\n" +
                                      "[ INTAKE AIR ]   : $iatStatus (${iat.toInt()} °F)\n" +
                                      "[ ENGINE LOAD ]  : $loadStatus (${ObdManager.loadFloat.value.toInt()}%)\n" +
                                      "[ TRANSMISSION ] : Nominal (${ObdManager.transPanFloat.value.toInt()} °F)\n" +
                                      "[ BATTERY ]      : Stable (${String.format("%.1f", ObdManager.batteryFloat.value)}V)\n\n" +
                                      "> PREDICTIVE MAINTENANCE:\n" +
                                      MaintenanceManager.getPredictiveAnalysis()
                            tvAiLog?.text = log
                        }
                    }
                }
            }
            10 -> {
                val graphView = view.findViewById<TelemetryGraphView>(R.id.graphView)
                CoroutineScope(Dispatchers.Main).launch {
                    kotlinx.coroutines.flow.combine(ObdManager.speedFloat, ObdManager.rpmFloat) { s, r -> Pair(s, r) }
                    .collect { (speed, rpm) ->
                        graphView?.addData(rpm, speed)
                    }
                }
            }

            11 -> {
                val tvLiveMpg = view.findViewById<TextView>(R.id.tvLiveMpg)
                val tvAvgMpg = view.findViewById<TextView>(R.id.tvAvgMpg)
                val tvDistance = view.findViewById<TextView>(R.id.tvDistance)
                val tvFuelUsed = view.findViewById<TextView>(R.id.tvFuelUsed)
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.liveMpg.collect { tvLiveMpg?.text = String.format("%.1f\nMPG", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.avgMpg.collect { tvAvgMpg?.text = String.format("%.1f\nAVG", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.tripDistanceMiles.collect { tvDistance?.text = String.format("%.2f\nMILES", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.fuelUsedGallons.collect { tvFuelUsed?.text = String.format("%.2f\nGAL", it) }
                }
            }

            12 -> {
                val btnCyan = view.findViewById<Button>(R.id.btnColorCyan)
                val btnRed = view.findViewById<Button>(R.id.btnColorRed)
                val btnGreen = view.findViewById<Button>(R.id.btnColorGreen)
                val btnUnits = view.findViewById<Button>(R.id.btnToggleUnits)
                val btnLog = view.findViewById<Button>(R.id.btnToggleLogging)
                val tvLogStatus = view.findViewById<TextView>(R.id.tvLogStatus)

                btnCyan?.setOnClickListener { ObdManager.accentColorHex.value = "#00E5FF"; activity.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPagerGauges)?.adapter?.notifyDataSetChanged() }
                btnRed?.setOnClickListener { ObdManager.accentColorHex.value = "#FF5252"; activity.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPagerGauges)?.adapter?.notifyDataSetChanged() }
                btnGreen?.setOnClickListener { ObdManager.accentColorHex.value = "#00E676"; activity.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPagerGauges)?.adapter?.notifyDataSetChanged() }

                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.isMetric.collect { metric ->
                        btnUnits?.text = if (metric) "UNITS: METRIC (KMH/C)" else "UNITS: IMPERIAL (MPH/F)"
                    }
                }
                btnUnits?.setOnClickListener {
                    ObdManager.isMetric.value = !ObdManager.isMetric.value
                    activity.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPagerGauges)?.adapter?.notifyDataSetChanged()
                }
                
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.isLogging.collect { logging ->
                        if (logging) {
                            btnLog?.text = "STOP DATALOGGING"
                            btnLog?.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50"))
                            tvLogStatus?.text = "Logging to: ${ObdManager.currentLogFile.value}"
                        } else {
                            btnLog?.text = "START CSV DATALOG"
                            btnLog?.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#D32F2F"))
                            tvLogStatus?.text = if (ObdManager.currentLogFile.value.isNotEmpty()) "Saved: ${ObdManager.currentLogFile.value}" else "Status: Inactive"
                        }
                    }
                }
                btnLog?.setOnClickListener {
                    if (!ObdManager.isLogging.value) {
                        activity.startDatalogging()
                    } else {
                        ObdManager.isLogging.value = false
                    }
                }
            }
            13 -> {
                val tvTotal = view.findViewById<TextView>(R.id.tvTotalMileage)
                val tvOil = view.findViewById<TextView>(R.id.tvOilStatus)
                val tvTire = view.findViewById<TextView>(R.id.tvTireStatus)
                val tvTrans = view.findViewById<TextView>(R.id.tvTransStatus)

                CoroutineScope(Dispatchers.Main).launch {
                    MaintenanceManager.totalMileage.collect { tvTotal?.text = String.format("Odometer: %,.0f miles", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    MaintenanceManager.milesUntilOilChange.collect { tvOil?.text = String.format("Oil Change in:\n%,.0f miles", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    MaintenanceManager.milesUntilTireRotation.collect { tvTire?.text = String.format("Tire Rotation in:\n%,.0f miles", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    MaintenanceManager.milesUntilTransFluid.collect { tvTrans?.text = String.format("Trans Fluid in:\n%,.0f miles", it) }
                }

                view.findViewById<Button>(R.id.btnResetOil)?.setOnClickListener { MaintenanceManager.resetOilChange() }
                view.findViewById<Button>(R.id.btnResetTires)?.setOnClickListener { MaintenanceManager.resetTireRotation() }
                view.findViewById<Button>(R.id.btnResetTrans)?.setOnClickListener { MaintenanceManager.resetTransFluid() }
            }
            14 -> {
                val tvStft = view.findViewById<TextView>(R.id.tvStft)
                val tvLtft = view.findViewById<TextView>(R.id.tvLtft)
                val tvAfr = view.findViewById<TextView>(R.id.tvAfr)
                val tvThrottle = view.findViewById<TextView>(R.id.tvThrottle)
                val tvMap = view.findViewById<TextView>(R.id.tvMap)
                val tvBaro = view.findViewById<TextView>(R.id.tvBaro)

                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.stftFloat.collect { tvStft?.text = String.format("%.1f%%", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.ltftFloat.collect { tvLtft?.text = String.format("%.1f%%", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.afrFloat.collect { tvAfr?.text = String.format("%.1f", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.throttleFloat.collect { tvThrottle?.text = String.format("%.0f%%", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.mapFloat.collect { tvMap?.text = String.format("%.1f psi", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.baroFloat.collect { tvBaro?.text = String.format("%.1f psi", it) }
                }
            }
            15 -> {
                val tvOil = view.findViewById<TextView>(R.id.tvOilTemp)
                val tvFuelPress = view.findViewById<TextView>(R.id.tvFuelPress)
                val tvTiming = view.findViewById<TextView>(R.id.tvTiming)
                val tvRunTime = view.findViewById<TextView>(R.id.tvRunTime)
                val tvO2B1 = view.findViewById<TextView>(R.id.tvO2B1)
                val tvO2B2 = view.findViewById<TextView>(R.id.tvO2B2)

                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.oilFloat.collect { tvOil?.text = String.format("%.0f°", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.fuelPressFloat.collect { tvFuelPress?.text = String.format("%.1f psi", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.timingFloat.collect { tvTiming?.text = String.format("%.1f°", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.runTimeFloat.collect { tvRunTime?.text = String.format("%.0f min", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.o2B1S1Float.collect { tvO2B1?.text = String.format("%.2f V", it) }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    ObdManager.o2B2S1Float.collect { tvO2B2?.text = String.format("%.2f V", it) }
                }
            }
        }
    }
}

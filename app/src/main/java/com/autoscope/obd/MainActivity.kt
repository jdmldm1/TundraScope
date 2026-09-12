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

    private var isHudMode = false
    private var lastVibrateTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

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
            ivHeroSpeed.setImageBitmap(bmp)
        }

        demoButton.setOnClickListener {
            ObdManager.startDemoMode()
            Toast.makeText(this, "Started Tundra 5.7L V8 Simulation", Toast.LENGTH_SHORT).show()
        }

        connectButton.setOnClickListener {
            showBluetoothDevicePicker()
        }

        btnDtcScan.setOnClickListener {
            showDtcDiagnosticDialog()
        }

        btnResetPeaks.setOnClickListener {
            ObdManager.resetPeaks()
            Toast.makeText(this, "Session Peaks Reset", Toast.LENGTH_SHORT).show()
        }

        btnQuickHud.setOnClickListener {
            isHudMode = !isHudMode
            mainContentLayout.scaleX = if (isHudMode) -1f else 1f
            btnQuickHud.text = if (isHudMode) "EXIT HUD" else "HUD"
            btnQuickHud.setBackgroundColor(if (isHudMode) 0xFF00E5FF.toInt() else 0xFF1B222C.toInt())
            btnQuickHud.setTextColor(if (isHudMode) 0xFF000000.toInt() else 0xFF00E5FF.toInt())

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
                statusText.text = "Status: $msg"
            }
        }
        scope.launch {
            ObdManager.connectionState.collect { state ->
                when (state) {
                    ConnectionState.CONNECTED -> {
                        statusText.setTextColor(0xFF00E676.toInt())
                        statusDot.setBackgroundColor(0xFF00E676.toInt())
                    }
                    ConnectionState.CONNECTING -> {
                        statusText.setTextColor(0xFFFFD600.toInt())
                        statusDot.setBackgroundColor(0xFFFFD600.toInt())
                    }
                    ConnectionState.ERROR -> {
                        statusText.setTextColor(0xFFFF1744.toInt())
                        statusDot.setBackgroundColor(0xFFFF1744.toInt())
                    }
                    ConnectionState.DISCONNECTED -> {
                        statusText.setTextColor(0xFF90A4AE.toInt())
                        statusDot.setBackgroundColor(0xFF90A4AE.toInt())
                    }
                }
            }
        }

        // Live Telemetry Streams
        scope.launch { ObdManager.speedFloat.collect { refreshHero() } }
        scope.launch {
            ObdManager.currentGear.collect {
                tvGearLabel.text = it.uppercase()
                refreshHero()
            }
        }
        scope.launch { ObdManager.engineRpm.collect { tvRpm.text = it } }
        scope.launch { ObdManager.transPanTemp.collect { tvTransPan.text = it } }
        scope.launch { ObdManager.transConverterTemp.collect { tvTransTC.text = it } }
        scope.launch { ObdManager.coolantTemp.collect { tvCoolant.text = it } }
        scope.launch { ObdManager.batteryVoltage.collect { tvBattery.text = it } }

        // Peak Hold Streams
        scope.launch { ObdManager.peakTransPan.collect { tvPeakPan.text = "Peak: ${it.toInt()}°F" } }
        scope.launch { ObdManager.peakTransTC.collect { tvPeakTC.text = "Peak: ${it.toInt()}°F" } }
        scope.launch { ObdManager.peakCoolant.collect { tvPeakCoolant.text = "Peak: ${it.toInt()}°F" } }
        scope.launch { ObdManager.peakRpm.collect { tvPeakRpm.text = String.format("Peak: %,d RPM", it.toInt()) } }

        // Launch Timer Streams
        scope.launch {
            ObdManager.zeroToSixtyTimer.collect {
                tvLaunchTimer.text = String.format("%.2fs", it)
            }
        }
        scope.launch { ObdManager.zeroToSixtyState.collect { tvLaunchState.text = it } }
        scope.launch {
            ObdManager.bestZeroToSixty.collect { best ->
                tvBestLaunch.text = if (best != null) String.format("Best: %.2fs", best) else "Best: --"
            }
        }

        // Warnings & Alerts
        scope.launch {
            ObdManager.warningActive.collect { active ->
                warningBanner.visibility = if (active) View.VISIBLE else View.GONE
                refreshHero()
                if (active) {
                    triggerHapticAlert()
                }
            }
        }
        scope.launch {
            ObdManager.warningText.collect { msg ->
                tvWarningMessage.text = "⚠️ $msg"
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

    @SuppressLint("MissingPermission")
    private fun showBluetoothDevicePicker() {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val bluetoothAdapter = bluetoothManager?.adapter ?: BluetoothAdapter.getDefaultAdapter()

        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth not supported on this device", Toast.LENGTH_SHORT).show()
            return
        }

        if (!bluetoothAdapter.isEnabled) {
            Toast.makeText(this, "Please turn on Bluetooth first", Toast.LENGTH_LONG).show()
            return
        }

        val bondedDevices = bluetoothAdapter.bondedDevices?.toList() ?: emptyList()

        if (bondedDevices.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("No Paired OBD Scanners Found")
                .setMessage("Please pair your OBD-II scanner (e.g. Veepeak OBDCheck BLE, OBDLink, or vLinker) in your phone's Android Bluetooth Settings first.")
                .setPositiveButton("Open Bluetooth Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val deviceNames = bondedDevices.map { "${it.name ?: "Unknown Device"} (${it.address})" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Select OBD-II Scanner")
            .setItems(deviceNames) { _, which ->
                val selectedDevice = bondedDevices[which]
                Toast.makeText(this, "Connecting to ${selectedDevice.name}...", Toast.LENGTH_SHORT).show()
                ObdManager.connect(
                    device = selectedDevice,
                    onConnected = {
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "Connected to ${selectedDevice.name}!", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onError = { err ->
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "Connection error: $err", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
            .setNeutralButton("Pair New Device") { _, _ ->
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDtcDiagnosticDialog() {
        val progressDialog = AlertDialog.Builder(this)
            .setTitle("Scanning ECU...")
            .setMessage("Reading Diagnostic Trouble Codes (DTC) via OBD-II Mode 03...")
            .setCancelable(false)
            .create()
        progressDialog.show()

        ObdManager.readTroubleCodes { codes ->
            runOnUiThread {
                progressDialog.dismiss()
                val message = if (codes.isEmpty()) {
                    "No diagnostic trouble codes found. ECU reports zero active faults! (Status: Clean)"
                } else {
                    codes.joinToString("\n\n") { (code, desc) -> "• $code: $desc" }
                }

                val builder = AlertDialog.Builder(this)
                    .setTitle(if (codes.isEmpty()) "Check Engine Status: Clean" else "Active Trouble Codes (${codes.size})")
                    .setMessage(message)
                    .setPositiveButton("OK", null)

                if (codes.isNotEmpty()) {
                    builder.setNegativeButton("Clear Codes (Reset CEL)") { _, _ ->
                        confirmClearDtc()
                    }
                }
                builder.show()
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
        val permissions = mutableListOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        }

        val needed = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1)
        }
    }
}

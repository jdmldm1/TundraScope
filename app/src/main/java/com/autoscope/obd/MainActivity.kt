package com.autoscope.obd

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private var isHudMode = false
    private var lastVibrateTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        requestMissingPermissions()

        // The portrait layout has the cards and buttons, the landscape one has the pager,
        // so any of these views can be missing.
        bindPortrait()
        bindAlerts()
        bindPager()
    }

    override fun onStart() {
        super.onStart()
        ObdConnectionService.start(this)
    }

    private fun <T> Flow<T>.show(block: (T) -> Unit) {
        lifecycleScope.launch { collect { block(it) } }
    }

    private fun bindPortrait() {
        val statusText = findViewById<TextView>(R.id.statusText) ?: return
        val statusDot = findViewById<View>(R.id.statusDot)
        val hero = findViewById<ImageView>(R.id.ivHeroSpeed)
        val metric = ObdManager.isMetric

        ObdManager.statusMessage.show { statusText.text = "Status: $it" }
        ObdManager.connectionState.show { state ->
            val color = when (state) {
                ConnectionState.CONNECTED -> 0xFF00E676.toInt()
                ConnectionState.CONNECTING -> 0xFFFFD600.toInt()
                ConnectionState.ERROR -> 0xFFFF1744.toInt()
                ConnectionState.DISCONNECTED -> 0xFF90A4AE.toInt()
            }
            statusText.setTextColor(color)
            statusDot.setBackgroundColor(color)
        }

        combine(ObdManager.flow(Sensor.SPEED), ObdManager.currentGear, ObdManager.alert, metric) { speed, gear, alert, m ->
            GaugeRenderer.drawHeroSpeedometer(speed, gear, ObdManager.peak(Sensor.SPEED), alert != null, m)
        }.show { hero.setImageBitmap(it) }

        fun value(id: Int, sensor: Sensor) = combine(ObdManager.flow(sensor), metric) { v, m ->
            Units.text(sensor.quantity, v, m)
        }.show { findViewById<TextView>(id).text = it }
        fun peak(id: Int, sensor: Sensor) = combine(ObdManager.peakFlow(sensor), metric) { v, m ->
            "Peak: ${Units.text(sensor.quantity, v, m)}"
        }.show { findViewById<TextView>(id).text = it }

        value(R.id.tvRpm, Sensor.RPM); peak(R.id.tvPeakRpm, Sensor.RPM)
        value(R.id.tvTransPan, Sensor.TRANS_PAN); peak(R.id.tvPeakPan, Sensor.TRANS_PAN)
        value(R.id.tvTransTC, Sensor.TRANS_CONVERTER); peak(R.id.tvPeakTC, Sensor.TRANS_CONVERTER)
        value(R.id.tvCoolant, Sensor.COOLANT); peak(R.id.tvPeakCoolant, Sensor.COOLANT)
        value(R.id.tvBattery, Sensor.BATTERY)
        ObdManager.currentGear.show { findViewById<TextView>(R.id.tvGearLabel).text = it.uppercase() }

        ObdManager.launchTime.show { findViewById<TextView>(R.id.tvLaunchTimer).text = "%.2fs".format(it) }
        ObdManager.launchState.show { findViewById<TextView>(R.id.tvLaunchState).text = it }
        ObdManager.bestLaunch.show { best ->
            findViewById<TextView>(R.id.tvBestLaunch).text = if (best != null) "Best: %.2fs".format(best) else "Best: --"
        }

        val demoButton = findViewById<Button>(R.id.demoButton)
        ObdManager.isDemo.show { demo ->
            demoButton.text = if (demo) "STOP DEMO STREAM" else "START 5.7L V8 DEMO STREAM"
            demoButton.backgroundTintList = ColorStateList.valueOf(if (demo) 0xFF757575.toInt() else 0xFFD32F2F.toInt())
        }
        demoButton.setOnClickListener {
            if (ObdManager.isDemoActive) {
                ObdManager.stopDemoMode()
                ObdManager.finishTrip()
            } else {
                BluetoothService.stop()
                ObdManager.startDemoMode()
            }
        }
        findViewById<Button>(R.id.connectButton).setOnClickListener { showDeviceSelectionDialog() }
        findViewById<Button>(R.id.btnDtcScan).setOnClickListener { showPage(Page.CODES) }
        findViewById<Button>(R.id.btnTow).setOnClickListener { showPage(Page.TOW) }
        findViewById<Button>(R.id.btnPages).setOnClickListener { choosePage { showPage(it) } }
        findViewById<Button>(R.id.btnResetPeaks).setOnClickListener {
            ObdManager.resetPeaks()
            toast("Session peaks reset")
        }

        val hud = findViewById<Button>(R.id.btnQuickHud)
        hud.setOnClickListener {
            isHudMode = !isHudMode
            findViewById<LinearLayout>(R.id.mainContentLayout).scaleX = if (isHudMode) -1f else 1f
            hud.text = if (isHudMode) "EXIT HUD" else "HUD"
            hud.backgroundTintList = ColorStateList.valueOf(if (isHudMode) 0xFF00E5FF.toInt() else 0xFF1B222C.toInt())
            hud.setTextColor(if (isHudMode) Color.BLACK else 0xFF00E5FF.toInt())
            if (isHudMode) toast("HUD mode on. Place the phone on the dash.")
        }
    }

    private fun bindAlerts() {
        val banner = findViewById<LinearLayout>(R.id.warningBanner)
        val message = findViewById<TextView>(R.id.tvWarningMessage)
        ObdManager.alert.show { alert ->
            banner.visibility = if (alert != null) View.VISIBLE else View.GONE
            if (alert != null) {
                message.text = "${alert.text}\nTap to dismiss for 5 minutes"
                banner.setBackgroundColor(if (alert.severity == Severity.ADVISORY) 0xFFBF5B00.toInt() else 0xFFB71C1C.toInt())
            }
        }
        banner.setOnClickListener { ObdManager.dismissAlert() }
        ObdManager.alert.distinctUntilChangedBy { it?.id }.show { if (it != null) vibrate() }
    }

    private fun bindPager() {
        val pager = findViewById<ViewPager2>(R.id.viewPagerGauges) ?: return
        val adapter = DashboardPagerAdapter(this)
        pager.adapter = adapter
        pager.setCurrentItem(Page.POWERTRAIN.ordinal, false)

        findViewById<ImageButton>(R.id.btnOpenPage).setOnClickListener {
            choosePage { pager.setCurrentItem(it.ordinal, false) }
        }
        findViewById<ImageButton>(R.id.btnNightMode).setOnClickListener {
            ObdManager.isNightMode.value = !ObdManager.isNightMode.value
        }
        val bluetooth = findViewById<ImageButton>(R.id.btnBluetooth)
        bluetooth.setOnClickListener { showDeviceSelectionDialog() }
        ObdManager.connectionState.show {
            bluetooth.setColorFilter(Color.parseColor(if (it == ConnectionState.CONNECTED) "#4CAF50" else "#F44336"))
        }
        val dimmer = findViewById<SeekBar>(R.id.dimmerSeekBar)
        fun applyBrightness() {
            window.attributes = window.attributes.apply {
                screenBrightness = when {
                    ObdManager.isNightMode.value -> 0.05f
                    // Full right leaves brightness to the phone. Never go fully dark.
                    dimmer.progress == dimmer.max -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    else -> (dimmer.progress.toFloat() / dimmer.max).coerceAtLeast(0.02f)
                }
            }
        }
        dimmer.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = applyBrightness()
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        ObdManager.isNightMode.show { applyBrightness() }
    }

    private fun choosePage(onChosen: (Page) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(R.string.open_page)
            .setItems(Page.values().map { it.title }.toTypedArray()) { _, which -> onChosen(Page.values()[which]) }
            .show()
    }

    /** Opens a pager page on its own, for the portrait layout. */
    private fun showPage(page: Page) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar)
        val view = layoutInflater.inflate(page.layout, null)
        dialog.setContentView(view)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        PageBinder(this).bind(view, page, scope)
        dialog.setOnDismissListener { scope.cancel() }
        lifecycleScope.coroutineContext[Job]?.invokeOnCompletion { if (dialog.isShowing) dialog.dismiss() }
        dialog.show()
    }

    private fun vibrate() {
        val now = System.currentTimeMillis()
        if (now - lastVibrateTime < 5000) return
        lastVibrateTime = now
        @Suppress("DEPRECATION")
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 150, 200), -1))
    }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun requestMissingPermissions() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wanted += Manifest.permission.BLUETOOTH_CONNECT
            wanted += Manifest.permission.BLUETOOTH_SCAN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) wanted += Manifest.permission.POST_NOTIFICATIONS
        val needed = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        ObdConnectionService.start(this)
    }

    @SuppressLint("MissingPermission")
    private fun showDeviceSelectionDialog() {
        fun explain(title: String, message: String) =
            AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()

        if (!ObdConnectionService.hasBluetoothPermission(this)) {
            requestMissingPermissions()
            explain("Permission needed", "Allow Nearby devices for AutoScope in Android Settings, then try again.")
            return
        }
        val adapter = BluetoothService.adapter(this)
        if (adapter == null || !adapter.isEnabled) {
            explain("Bluetooth is off", "Turn on Bluetooth first.")
            return
        }
        val paired = adapter.bondedDevices.sortedByDescending(BluetoothService::looksLikeAdapter)
        if (paired.isEmpty()) {
            explain("No devices", "Pair your OBD2 adapter in Android Settings first.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Choose your OBD2 adapter")
            .setItems(paired.map { it.name ?: "Unknown" }.toTypedArray()) { _, which ->
                BluetoothService.connectManually(this, paired[which])
                ObdConnectionService.start(this)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showExpandedGauge(info: GaugeInfo) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setContentView(R.layout.dialog_expanded_gauge)
        val image = dialog.findViewById<ImageView>(R.id.ivLargeGauge)
        val job = lifecycleScope.launch {
            combine(ObdManager.flow(info.sensor), ObdManager.isMetric) { v, m -> info.draw(v, m, 3f) }
                .collect { image.setImageBitmap(it) }
        }
        dialog.setOnDismissListener { job.cancel() }
        image.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }
}

class DashboardPagerAdapter(private val activity: MainActivity) : RecyclerView.Adapter<DashboardPagerAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        var scope: CoroutineScope? = null
    }

    override fun getItemViewType(position: Int) = position
    override fun getItemCount() = Page.values().size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(Page.values()[viewType].layout, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = Unit

    // Pages only update while they're on screen.
    override fun onViewAttachedToWindow(holder: Holder) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        holder.scope = scope
        PageBinder(activity).bind(holder.itemView, Page.values()[holder.itemViewType], scope)
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        holder.scope?.cancel()
        holder.scope = null
    }
}

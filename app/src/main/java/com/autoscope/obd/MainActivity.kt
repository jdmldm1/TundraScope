package com.autoscope.obd

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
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
        val truck = findViewById<View>(R.id.truck)
        val hero = findViewById<ImageView>(R.id.ivHeroSpeed)
        val metric = ObdManager.isMetric

        ObdManager.statusMessage.show { statusText.text = it }
        ObdManager.connectionState.show { state ->
            val color = when (state) {
                ConnectionState.CONNECTED -> Palette.good
                ConnectionState.CONNECTING -> Palette.advisory
                ConnectionState.ERROR -> Palette.critical
                ConnectionState.DISCONNECTED -> Palette.textFaint
            }
            statusDot.backgroundTintList = ColorStateList.valueOf(color)
            val idle = state == ConnectionState.DISCONNECTED
            truck.visibility = if (idle) View.VISIBLE else View.GONE
            hero.visibility = if (idle) View.GONE else View.VISIBLE
        }
        // Once a real truck is connected these are in the way. The bar below can still change the adapter.
        combine(ObdManager.connectionState, ObdManager.isDemo) { state, demo -> state != ConnectionState.CONNECTED || demo }
            .show { findViewById<View>(R.id.startButtons).visibility = if (it) View.VISIBLE else View.GONE }

        combine(ObdManager.flow(Sensor.SPEED), ObdManager.currentGear, ObdManager.alert, metric) { speed, gear, alert, m ->
            GaugeRenderer.drawSpeedometer(speed, gear, ObdManager.peak(Sensor.SPEED), Palette.of(alert), m, 3f)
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
        ObdManager.currentGear.show {
            findViewById<TextView>(R.id.tvGearLabel).text = it.removePrefix("~")
            findViewById<TextView>(R.id.tvGearNote).text = when {
                it == Units.NO_DATA -> ""
                it.startsWith("~") -> "Estimated from speed"
                else -> "Read from the truck"
            }
        }

        ObdManager.launchTime.show { findViewById<TextView>(R.id.tvLaunchTimer).text = "%.2fs".format(it) }
        ObdManager.launchState.show { findViewById<TextView>(R.id.tvLaunchState).text = it }
        ObdManager.bestLaunch.show { best ->
            findViewById<TextView>(R.id.tvBestLaunch).text = if (best != null) "Best: %.2fs".format(best) else "Best: --"
        }

        val demoButton = findViewById<Button>(R.id.demoButton)
        ObdManager.isDemo.show { demo ->
            demoButton.text = if (demo) "Stop the demo" else "Try the demo"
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
        findViewById<View>(R.id.btnAdapter).setOnClickListener { showDeviceSelectionDialog() }
        findViewById<View>(R.id.btnDtcScan).setOnClickListener { showPage(Page.CODES) }
        findViewById<View>(R.id.btnTow).setOnClickListener { showPage(Page.TOW) }
        findViewById<View>(R.id.btnPages).setOnClickListener { choosePage { showPage(it) } }
        findViewById<Button>(R.id.btnResetPeaks).setOnClickListener {
            ObdManager.resetPeaks()
            toast("Session peaks reset")
        }

        val hud = findViewById<Button>(R.id.btnQuickHud)
        hud.setOnClickListener {
            isHudMode = !isHudMode
            findViewById<LinearLayout>(R.id.mainContentLayout).scaleX = if (isHudMode) -1f else 1f
            findViewById<View>(R.id.navBar).visibility = if (isHudMode) View.GONE else View.VISIBLE
            hud.text = if (isHudMode) "Exit HUD" else "HUD"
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
                banner.backgroundTintList = ContextCompat.getColorStateList(
                    this, if (alert.severity == Severity.ADVISORY) R.color.advisory_banner else R.color.critical_banner
                )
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
            bluetooth.setColorFilter(if (it == ConnectionState.CONNECTED) Palette.good else Palette.textDim)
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

    /** Every page as a tile, grouped by what it's for. */
    private fun choosePage(onChosen: (Page) -> Unit) {
        val view = layoutInflater.inflate(R.layout.page_panel, null)
        val dialog = fullScreen(view, getString(R.string.all_pages))
        view.findViewById<View>(R.id.panelText).visibility = View.GONE
        val list = view.findViewById<LinearLayout>(R.id.panelList)
        val columns = resources.getInteger(R.integer.figure_columns)
        for (group in PageGroup.values()) {
            list.addView(TextView(this, null, 0, R.style.CardTitle).apply { text = group.title; setPadding(dp(2), dp(8), 0, dp(4)) })
            for (pages in Page.values().filter { it.group == group }.chunked(columns)) {
                val row = LinearLayout(this)
                for (i in 0 until columns) {
                    val page = pages.getOrNull(i)
                    val tile = if (page == null) View(this) else TextView(this, null, 0, R.style.PageTile).apply {
                        text = page.title
                        setOnClickListener { dialog.dismiss(); onChosen(page) }
                    }
                    row.addView(tile, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        topMargin = dp(4); bottomMargin = dp(4); if (i > 0) marginStart = dp(8)
                    })
                }
                list.addView(row)
            }
        }
        dialog.show()
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    /** Opens a pager page on its own, for the portrait layout. */
    private fun showPage(page: Page) {
        val view = layoutInflater.inflate(page.layout, null)
        val dialog = fullScreen(view, page.title)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        PageBinder(this).bind(view, page, scope)
        dialog.setOnDismissListener { scope.cancel() }
        dialog.show()
    }

    /** A window of its own whose title goes back. */
    private fun fullScreen(view: View, title: String): Dialog {
        val dialog = Dialog(this, R.style.Theme_TundraScope)
        dialog.setContentView(view)
        view.findViewById<TextView>(R.id.tvPageTitle).apply {
            text = title
            contentDescription = "$title, back"
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_back, 0, 0, 0)
            compoundDrawablePadding = dp(12)
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { dialog.dismiss() }
        }
        lifecycleScope.coroutineContext[Job]?.invokeOnCompletion { if (dialog.isShowing) dialog.dismiss() }
        return dialog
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) wanted += Manifest.permission.BLUETOOTH_CONNECT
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
            explain("Permission needed", "Allow Nearby devices for TundraScope in Android Settings, then try again.")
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

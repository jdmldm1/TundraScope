package com.autoscope.obd

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarNotificationManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** Sets up shared state for every entry point: phone, Android Auto and the background service. */
class TundraScopeApp : Application() {
    lateinit var trips: TripStore
        private set

    override fun onCreate() {
        super.onCreate()
        Palette.load(this)
        AppSettings.init(this)
        MaintenanceManager.init(this)
        trips = TripStore(this)
        ObdManager.customPids = { AppSettings.customPids.value }
        ObdManager.tripSink = object : TripSink {
            override fun save(trip: TripSummary) = trips.save(trip)
            override fun addMiles(miles: Double) = MaintenanceManager.addTripMileage(miles)
        }
        AlertNotifier(this).start()
    }

    companion object {
        fun trips(context: Context): TripStore = (context.applicationContext as TundraScopeApp).trips
    }
}

/** Speaks each new alert and posts it as a notification on the phone and the car screen. */
private class AlertNotifier(private val context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    // Lowers music while speaking instead of stopping it.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var lastSpokenId: String? = null
    private var lastSpokenMs = 0L

    fun start() {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Vehicle alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            ObdManager.alert.distinctUntilChangedBy { it?.id }.collect { alert ->
                if (alert == null) CarNotificationManager.from(context).cancel(ID) else announce(alert)
            }
        }
    }

    private fun announce(alert: Alert) {
        val now = System.currentTimeMillis()
        // An alert hovering around its limit shouldn't repeat itself constantly.
        if (alert.id == lastSpokenId && now - lastSpokenMs < 60_000) return
        lastSpokenId = alert.id
        lastSpokenMs = now
        val demo = ObdManager.isDemo.value
        notify(alert, demo)
        if (AppSettings.voiceAlerts.value) speak(if (demo) "Demo. ${alert.spoken}" else alert.spoken)
    }

    @SuppressLint("MissingPermission")
    private fun notify(alert: Alert, demo: Boolean) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val title = if (alert.severity == Severity.CRITICAL) "Stop or ease off" else "Vehicle alert"
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_truck)
            .setColor(if (alert.severity == Severity.ADVISORY) Palette.advisory else Palette.critical)
            .setContentTitle(if (demo) "DEMO: $title" else title)
            .setContentText(alert.text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(ObdConnectionService.openApp(context))
            .setAutoCancel(true)
            .extend(CarAppExtender.Builder().setImportance(NotificationManagerCompat.IMPORTANCE_HIGH).build())
        CarNotificationManager.from(context).notify(ID, builder)
    }

    private fun speak(text: String) {
        val engine = tts
        if (engine == null) {
            pending = text
            tts = TextToSpeech(context) { status ->
                ready = status == TextToSpeech.SUCCESS
                tts?.setAudioAttributes(attributes)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) { audio.abandonAudioFocusRequest(focus) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { audio.abandonAudioFocusRequest(focus) }
                })
                pending?.let { if (ready) say(it) }
                pending = null
            }
        } else if (ready) {
            say(text)
        } else {
            pending = text
        }
    }

    private fun say(text: String) {
        audio.requestAudioFocus(focus)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alert")
    }

    private companion object {
        const val CHANNEL = "alerts"
        const val ID = 2
    }
}

/** Keeps the adapter connected and trips recording while the screen is off or another app is open. */
class ObdConnectionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Connection", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(ID, notification(ObdManager.statusMessage.value))
        if (intent?.action == ACTION_STOP) {
            BluetoothService.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        BluetoothService.start(this)
        if (watcher?.isActive != true) watcher = scope.launch {
            combine(ObdManager.connectionState, ObdManager.statusMessage) { state, message -> state to message }
                .collect { (state, message) ->
                    if (state == ConnectionState.DISCONNECTED && !BluetoothService.isRunning) {
                        // Stop watching too, or a late status would leave a notification behind with no service.
                        watcher?.cancel()
                        ServiceCompat.stopForeground(this@ObdConnectionService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(ID, notification(message))
                    }
                }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancelAll()
        BluetoothService.stop()
        ObdManager.finishTrip()
        CsvLogger.stop()
        super.onDestroy()
    }

    private fun CoroutineScope.cancelAll() = coroutineContext[Job]?.cancel()

    private fun notification(message: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ObdConnectionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_truck)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(this))
            .addAction(0, "Disconnect", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "connection"
        private const val ID = 1
        private const val ACTION_STOP = "com.autoscope.obd.STOP"

        fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )

        fun hasBluetoothPermission(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            if (!hasBluetoothPermission(context) || ObdManager.isDemoActive) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, ObdConnectionService::class.java))
            } catch (e: IllegalStateException) {
                // Android can refuse a background start. Android Auto keeps this process alive anyway.
                Log.w("TundraScope", "Foreground service not allowed, connecting directly", e)
                BluetoothService.start(context)
            }
        }
    }
}

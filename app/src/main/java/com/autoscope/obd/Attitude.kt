package com.autoscope.obd

import android.content.Context
import android.hardware.Sensor as PhoneSensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.atan2
import kotlin.math.hypot

/** Degrees. Pitch is positive nose up, roll is positive leaning right. */
data class Tilt(val pitch: Float, val roll: Float) {
    operator fun minus(o: Tilt) = Tilt(pitch - o.pitch, roll - o.roll)

    companion object {
        val UNKNOWN = Tilt(Float.NaN, Float.NaN)

        /**
         * Tilt of a phone mounted upright facing the driver, from the gravity sensor.
         * [right], [up] and [out] are gravity along the screen's right edge, top edge and towards the viewer.
         */
        fun fromGravity(right: Float, up: Float, out: Float) = Tilt(
            pitch = Math.toDegrees(-atan2(out, hypot(right, up)).toDouble()).toFloat(),
            roll = Math.toDegrees(-atan2(right, up).toDouble()).toFloat()
        )
    }
}

/** Pitch and roll from the phone's own sensors, relative to a level position the driver sets. */
object Attitude : SensorEventListener {
    private val _tilt = MutableStateFlow(Tilt.UNKNOWN)
    val tilt: StateFlow<Tilt> = _tilt

    /** False until level is set. A phone in a pocket would otherwise show nonsense as if it were real. */
    val isLevelSet = MutableStateFlow(false)
    private var raw = Tilt.UNKNOWN
    private var level = Tilt(0f, 0f)
    private var display: Display? = null
    private var users = 0

    @Synchronized
    fun acquire(context: Context) {
        if (users++ > 0) return
        val manager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        display = (context.applicationContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        manager.getDefaultSensor(PhoneSensor.TYPE_GRAVITY)?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    @Synchronized
    fun release(context: Context) {
        if (--users > 0) return
        users = 0
        (context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
    }

    fun setLevel() {
        if (raw.pitch.isNaN()) return
        level = raw
        isLevelSet.value = true
        _tilt.value = Tilt(0f, 0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        // The sensor's axes are fixed to the phone, so follow the screen's rotation.
        val now = when (display?.rotation) {
            Surface.ROTATION_90 -> Tilt.fromGravity(-y, x, z)
            Surface.ROTATION_180 -> Tilt.fromGravity(-x, -y, z)
            Surface.ROTATION_270 -> Tilt.fromGravity(y, -x, z)
            else -> Tilt.fromGravity(x, y, z)
        }
        raw = if (raw.pitch.isNaN()) now else Tilt(raw.pitch + (now.pitch - raw.pitch) * 0.2f, raw.roll + (now.roll - raw.roll) * 0.2f)
        if (isLevelSet.value) _tilt.value = raw - level
    }

    override fun onAccuracyChanged(sensor: PhoneSensor?, accuracy: Int) = Unit
}

package com.autoscope.obd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws every gauge on the phone and the car screen. They share one dial: ticks, an arc in the
 * accent colour and a red needle. The rim, arc and figures change colour only for a warning.
 */
object GaugeRenderer {

    /** Width and height of every gauge at a scale of 1. */
    const val SIZE = 240
    private const val CENTER = SIZE / 2f
    private const val START = 135f
    private const val SWEEP = 270f
    private const val ARC = 102f

    /** Position along the dial. No data sits at zero. */
    private fun fraction(value: Float, min: Float, max: Float) =
        if (value.isNaN()) 0f else ((value - min) / (max - min)).coerceIn(0f, 1f)

    /** Speedometer with the gear in the gap at the bottom. [warning] colours the rim. */
    fun drawSpeedometer(speedMph: Float, gear: String, peakMph: Float, warning: Int?, metric: Boolean, scale: Float = 1f): Bitmap {
        // Whole numbers in the units shown: 0 to 120 mph, or 0 to 200 km/h.
        val top = if (metric) 200 else 120
        val shown = Units.convert(Quantity.SPEED, speedMph, metric)
        return drawBigDial(
            shown, top.toFloat(), Units.convert(Quantity.SPEED, peakMph, metric),
            (0..top step if (metric) 40 else 20).map { it.toString() },
            Units.number(Quantity.SPEED, speedMph, metric), Units.label(Quantity.SPEED, metric), gear, warning, scale
        )
    }

    /** Tachometer numbered in thousands. */
    fun drawTachometer(rpm: Float, peakRpm: Float, scale: Float = 1f): Bitmap = drawBigDial(
        rpm, 8000f, peakRpm, (0..8).map { it.toString() },
        Units.number(Quantity.RPM, rpm, false), Units.label(Quantity.RPM, false), "x1000", null, scale
    )

    private fun drawBigDial(
        value: Float, max: Float, peak: Float, numbers: List<String>, digits: String, unit: String, footer: String, warning: Int?, scale: Float
    ): Bitmap = draw(scale) {
        face(warning)
        val parts = (numbers.size - 1) * 4
        for (i in 0..parts) tick(i / parts.toFloat(), 93f, if (i % 4 == 0) 82f else 88f, Palette.textDim, if (i % 4 == 0) 2.5f else 1.2f)
        numbers.forEachIndexed { i, number ->
            val angle = angle(i / (numbers.size - 1f))
            text(number, CENTER + 67f * cos(angle), CENTER + 67f * sin(angle) + 4.8f, 13.5f, Palette.textDim, Fonts.digits)
        }
        arc(fraction(value, 0f, max), Palette.accent.value)
        if (peak > 0f) tick(fraction(peak, 0f, max), ARC + 7f, ARC - 7f, Palette.text, 3f)
        needle(fraction(value, 0f, max), 58f)
        text(digits, CENTER, CENTER + 14f, 52f, Palette.text, Fonts.digits, 100f)
        text(unit, CENTER, CENTER + 33f, 14f, Palette.textDim, Fonts.label)
        text(footer, CENTER, CENTER + 92f, 20f, Palette.text, Fonts.digits, 110f)
    }

    fun drawCircularGauge(
        value: Float, min: Float, max: Float, unit: String, displayValue: String, label: String,
        warning: Int? = null, peakValue: Float? = null, scale: Float = 1f
    ): Bitmap = draw(scale) {
        face(warning)
        for (i in 0..12) tick(i / 12f, 92f, if (i % 3 == 0) 83f else 87f, Palette.outline, if (i % 3 == 0) 2.5f else 1.5f)
        arc(fraction(value, min, max), warning ?: Palette.accent.value)
        if (peakValue != null && peakValue > min) tick(fraction(peakValue, min, max), ARC + 7f, ARC - 7f, Palette.text, 3f)
        needle(fraction(value, min, max), 76f)
        text(label, CENTER, CENTER - 32f, 18f, Palette.textDim, Fonts.label, 122f)
        text(displayValue, CENTER, CENTER + 20f, 54f, warning ?: Palette.text, Fonts.digits, 140f)
        text(unit, CENTER, CENTER + 46f, 18f, Palette.textDim, Fonts.label, 100f)
    }

    /** 0-60 mph timer. The arc fills over 8 seconds. */
    fun drawLaunchTimerGauge(timeSec: Float, stateText: String, bestTimeSec: Float?, scale: Float = 1f): Bitmap = draw(scale) {
        face(null)
        for (i in 0..8) tick(i / 8f, 92f, 84f, Palette.outline, 2f)
        arc(fraction(timeSec, 0f, 8f), Palette.accent.value)
        text("0-60 mph", CENTER, CENTER - 32f, 18f, Palette.textDim, Fonts.label, 122f)
        text("%.2f".format(timeSec), CENTER, CENTER + 18f, 52f, Palette.text, Fonts.digits, 140f)
        text(stateText, CENTER, CENTER + 42f, 14f, Palette.textDim, Fonts.label, 140f)
        text(bestTimeSec?.let { "Best %.2f".format(it) } ?: "Best --", CENTER, CENTER + 88f, 17f, Palette.text, Fonts.digits, 100f)
    }

    /** Horizon that tilts with roll and moves with pitch. The red marks stand for the truck. */
    fun drawInclinometer(pitch: Float, roll: Float, scale: Float = 1f): Bitmap = draw(scale) {
        val known = !pitch.isNaN() && !roll.isNaN()
        face(if (known && (abs(roll) > 25f || abs(pitch) > 30f)) Palette.critical else null)
        save()
        clipPath(Path().apply { addCircle(CENTER, CENTER, ARC + 8f, Path.Direction.CW) })
        if (known) {
            // The truck stays still on screen, so the ground turns the opposite way.
            rotate(-roll, CENTER, CENTER)
            val horizon = CENTER + pitch.coerceIn(-45f, 45f) * 2f
            drawRect(-CENTER, horizon, SIZE + CENTER, SIZE * 2f, fill(Palette.surfaceHigh))
            drawLine(-CENTER, horizon, SIZE + CENTER, horizon, stroke(Palette.accent.value, 3f))
        }
        restore()
        for (side in listOf(-1, 1)) drawLine(CENTER + side * 104f, CENTER, CENTER + side * 76f, CENTER, stroke(Palette.brand, 5f))
        fun line(name: String, degrees: Float, y: Float) {
            text(name, CENTER, y - 34f, 16f, Palette.textDim, Fonts.label)
            text(if (known) Units.whole(degrees) + "°" else Units.NO_DATA, CENTER, y, 40f, Palette.text, Fonts.digits)
        }
        line("Pitch", pitch, CENTER - 12f)
        line("Roll", roll, CENTER + 66f)
    }

    private fun draw(scale: Float, block: Canvas.() -> Unit): Bitmap {
        val size = (SIZE * scale).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { scale(scale, scale) }.block()
        return bitmap
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun stroke(color: Int, width: Float) = fill(color).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
    }

    /** Radians clockwise from the right, for a position along the dial. */
    private fun angle(fraction: Float) = Math.toRadians((START + SWEEP * fraction).toDouble()).toFloat()

    private fun Canvas.face(warning: Int?) {
        val radius = CENTER - 4f
        drawCircle(CENTER, CENTER, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(CENTER, CENTER, radius, Palette.surfaceHigh, Palette.surface, Shader.TileMode.CLAMP)
        })
        drawCircle(CENTER, CENTER, radius, stroke(warning ?: Palette.outline, if (warning != null) 5f else 2f))
    }

    private fun Canvas.arc(fraction: Float, color: Int) {
        val oval = RectF(CENTER - ARC, CENTER - ARC, CENTER + ARC, CENTER + ARC)
        drawArc(oval, START, SWEEP, false, stroke(Palette.outline, 7f))
        if (fraction > 0f) drawArc(oval, START, SWEEP * fraction, false, stroke(color, 7f))
    }

    private fun Canvas.tick(fraction: Float, from: Float, to: Float, color: Int, width: Float) {
        val a = angle(fraction)
        drawLine(CENTER + from * cos(a), CENTER + from * sin(a), CENTER + to * cos(a), CENTER + to * sin(a), stroke(color, width))
    }

    /** Tapers from [from] out to the arc, leaving the middle clear for the figures. */
    private fun Canvas.needle(fraction: Float, from: Float) {
        val a = angle(fraction)
        val (x, y) = cos(a) to sin(a)
        fun Path.point(radius: Float, side: Float, first: Boolean = false) {
            val px = CENTER + radius * x - side * y
            val py = CENTER + radius * y + side * x
            if (first) moveTo(px, py) else lineTo(px, py)
        }
        val shape = Path().apply {
            point(from, -3.4f, first = true)
            point(ARC + 5f, -1.3f)
            point(ARC + 5f, 1.3f)
            point(from, 3.4f)
            close()
        }
        drawPath(shape, fill(Palette.brand))
    }

    private fun Canvas.text(text: String, x: Float, y: Float, size: Float, color: Int, face: Typeface, maxWidth: Float = SIZE.toFloat()) {
        val paint = fill(color).apply {
            typeface = face
            textAlign = Paint.Align.CENTER
            textSize = size
        }
        val width = paint.measureText(text)
        if (width > maxWidth) paint.textSize = size * maxWidth / width
        drawText(text, x, y, paint)
    }
}

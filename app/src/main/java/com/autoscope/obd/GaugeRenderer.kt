package com.autoscope.obd

import android.graphics.*
import kotlin.math.cos
import kotlin.math.sin

object GaugeRenderer {

    private const val STD_SIZE = 240

    /** Position along the dial. No data sits at zero. */
    private fun fraction(value: Float, min: Float, max: Float) =
        if (value.isNaN()) 0f else ((value - min) / (max - min)).coerceIn(0f, 1f)

    /**
     * Hero Cockpit Speedometer:
     * Prominent center dial featuring outer ticks, glowing electric sweep,
     * sweeping needle, large digital speed readout, peak speed marker, and automatic gear indicator pill.
     */
    fun drawHeroSpeedometer(
        speedMph: Float,
        gear: String,
        peakSpeedMph: Float = 0f,
        isWarning: Boolean = false,
        metric: Boolean = false,
        scale: Float = 1f
    ): Bitmap {
        val baseSize = 280
        val size = (baseSize * scale).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        val center = baseSize / 2f
        val radius = center - 22f

        // 1. Dial Face (Dark Gunmetal with subtle radial gradient)
        val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center, center, radius,
                intArrayOf(Color.parseColor("#1E2028"), Color.parseColor("#0F1014")),
                floatArrayOf(0.35f, 1f),
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, radius + 10f, facePaint)

        // 2. Bezel Metallic Ring (Red glow if warning active)
        val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isWarning) Color.parseColor("#FF1744") else Color.parseColor("#373B47")
            style = Paint.Style.STROKE
            strokeWidth = if (isWarning) 5f else 3f
        }
        canvas.drawCircle(center, center, radius + 8f, bezelPaint)

        // 3. Tick Marks (from 135 deg to 405 deg)
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5161")
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
        }

        for (i in 0..12) {
            val angleDeg = 135f + (i * (270f / 12f))
            val angleRad = Math.toRadians(angleDeg.toDouble())
            val isMajor = (i % 2 == 0)
            val p = if (isMajor) majorTickPaint else tickPaint
            val tickLen = if (isMajor) 14f else 8f

            val startX = center + (radius - 2f) * cos(angleRad).toFloat()
            val startY = center + (radius - 2f) * sin(angleRad).toFloat()
            val stopX = center + (radius - 2f - tickLen) * cos(angleRad).toFloat()
            val stopY = center + (radius - 2f - tickLen) * sin(angleRad).toFloat()

            canvas.drawLine(startX, startY, stopX, stopY, p)
        }

        // 4. Background Track Arc
        val oval = RectF(center - radius + 16f, center - radius + 16f, center + radius - 16f, center + radius - 16f)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E2128")
            style = Paint.Style.STROKE
            strokeWidth = 16f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)

        // 5. Electric Cyan Speed Sweep Arc
        val pct = fraction(speedMph, 0f, 120f)
        val sweepAngle = 270f * pct
        if (sweepAngle > 0f) {
            val speedArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#00E5FF")
                style = Paint.Style.STROKE
                strokeWidth = 16f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawArc(oval, 135f, sweepAngle, false, speedArcPaint)
        }

        // 5b. Peak Speed Marker Tick
        if (peakSpeedMph > 2f) {
            val peakPct = (peakSpeedMph / 120f).coerceIn(0f, 1f)
            val peakAngleDeg = 135f + (270f * peakPct)
            val peakRad = Math.toRadians(peakAngleDeg.toDouble())
            val pX1 = center + (radius - 2f) * cos(peakRad).toFloat()
            val pY1 = center + (radius - 2f) * sin(peakRad).toFloat()
            val pX2 = center + (radius - 24f) * cos(peakRad).toFloat()
            val pY2 = center + (radius - 24f) * sin(peakRad).toFloat()
            val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFD600")
                strokeWidth = 3f
            }
            canvas.drawLine(pX1, pY1, pX2, pY2, peakPaint)
        }

        // 6. Sweeping Needle
        val needleAngleDeg = 135f + sweepAngle
        val needleRad = Math.toRadians(needleAngleDeg.toDouble())
        val needleLen = radius - 20f
        val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF1744")
            strokeWidth = 4f
            strokeCap = Paint.Cap.ROUND
        }
        val needleX = center + needleLen * cos(needleRad).toFloat()
        val needleY = center + needleLen * sin(needleRad).toFloat()
        canvas.drawLine(center, center, needleX, needleY, needlePaint)

        // 7. Center Hub
        val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0D0E12")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, 46f, hubPaint)

        val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawCircle(center, center, 46f, hubRing)

        // 8. Large Speed Digits
        val speedTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 48f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(Units.number(Quantity.SPEED, speedMph, metric), center, center + 6f, speedTextPaint)

        // 9. "MPH" Unit
        val mphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.1f
        }
        canvas.drawText(Units.label(Quantity.SPEED, metric), center, center + 26f, mphPaint)

        // 10. Gear Pill Box at Bottom Center
        val pillRect = RectF(center - 46f, center + 50f, center + 46f, center + 78f)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#21252D")
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(pillRect, 8f, 8f, pillBg)

        val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3F4756")
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
        }
        canvas.drawRoundRect(pillRect, 8f, 8f, pillBorder)

        val gearTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD600")
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(gear.uppercase(), center, center + 69f, gearTextPaint)

        // 11. Subtle "TUNDRA i-FORCE" header
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#78909C")
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.08f
        }
        canvas.drawText("5.7L V8 i-FORCE", center, center - 62f, headerPaint)

        return bitmap
    }

    /**
     * Standard Circular Satellite Gauges with Peak-Hold Marker
     */
    fun drawCircularGauge(
        value: Float,
        min: Float,
        max: Float,
        unit: String,
        displayValue: String,
        label: String,
        accentColor: Int,
        warningColor: Int? = null,
        isWarning: Boolean = false,
        peakValue: Float? = null,
        scale: Float = 1f
    ): Bitmap {
        val baseSize = STD_SIZE
        val size = (baseSize * scale).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        val center = baseSize / 2f
        val radius = center - 22f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isWarning) Color.parseColor("#261418") else Color.parseColor("#15161A")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, center - 2f, bgPaint)

        val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isWarning) Color.parseColor("#FF1744") else Color.parseColor("#262930")
            style = Paint.Style.STROKE
            strokeWidth = if (isWarning) 4f else 2.5f
        }
        canvas.drawCircle(center, center, center - 3f, bezelPaint)

        val oval = RectF(center - radius, center - radius, center + radius, center + radius)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22252C")
            style = Paint.Style.STROKE
            strokeWidth = 16f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)

        val pct = fraction(value, min, max)
        val sweepAngle = 270f * pct
        val arcColor = if (isWarning && warningColor != null) warningColor else accentColor

        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = arcColor
            style = Paint.Style.STROKE
            strokeWidth = 16f
            strokeCap = Paint.Cap.ROUND
        }
        if (sweepAngle > 0f) {
            canvas.drawArc(oval, 135f, sweepAngle, false, valPaint)
        }

        // Peak Hold Marker
        if (peakValue != null && peakValue > min) {
            val peakPct = ((peakValue - min) / (max - min)).coerceIn(0f, 1f)
            val peakAngle = 135f + (270f * peakPct)
            val peakRad = Math.toRadians(peakAngle.toDouble())
            val pX1 = center + (radius + 2f) * cos(peakRad).toFloat()
            val pY1 = center + (radius + 2f) * sin(peakRad).toFloat()
            val pX2 = center + (radius - 18f) * cos(peakRad).toFloat()
            val pY2 = center + (radius - 18f) * sin(peakRad).toFloat()
            val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFD600")
                strokeWidth = 3f
            }
            canvas.drawLine(pX1, pY1, pX2, pY2, peakPaint)
        }

        // Needle indicator on the satellite gauge
        val needleAngleDeg = 135f + sweepAngle
        val needleRad = Math.toRadians(needleAngleDeg.toDouble())
        val needleX = center + (radius - 12f) * cos(needleRad).toFloat()
        val needleY = center + (radius - 12f) * sin(needleRad).toFloat()
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(needleX, needleY, 4f, dotPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(displayValue, center, center + 8f, textPaint)

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = arcColor
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(unit, center, center + 34f, unitPaint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E99A4")
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.05f
        }
        canvas.drawText(label.uppercase(), center, center - 38f, labelPaint)

        return bitmap
    }

    /**
     * Dedicated 0-60 MPH Performance Gauge (TRD Sport Mode)
     */
    fun drawLaunchTimerGauge(
        timeSec: Float,
        stateText: String,
        bestTimeSec: Float?,
        scale: Float = 1f
    ): Bitmap {
        val baseSize = STD_SIZE
        val size = (baseSize * scale).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        val center = baseSize / 2f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#15161A")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, center - 2f, bgPaint)

        val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D50000")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawCircle(center, center, center - 3f, bezelPaint)

        // Outer progress arc based on 0-60 target (8.0 sec max scale)
        val oval = RectF(center - 90f, center - 90f, center + 90f, center + 90f)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22252C")
            style = Paint.Style.STROKE
            strokeWidth = 12f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)

        val pct = (timeSec / 8.0f).coerceIn(0f, 1f)
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E676")
            style = Paint.Style.STROKE
            strokeWidth = 12f
            strokeCap = Paint.Cap.ROUND
        }
        if (pct > 0f) {
            canvas.drawArc(oval, 135f, 270f * pct, false, valPaint)
        }

        // Labels
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD600")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.05f
        }
        canvas.drawText("0-60 MPH TIMER", center, center - 42f, headerPaint)

        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(String.format("%.2fs", timeSec), center, center + 8f, timePaint)

        val statePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(stateText, center, center + 34f, statePaint)

        val bestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E99A4")
            textSize = 12f
            textAlign = Paint.Align.CENTER
        }
        val bestStr = if (bestTimeSec != null) String.format("Best: %.2fs", bestTimeSec) else "Best: --"
        canvas.drawText(bestStr, center, center + 54f, bestPaint)

        return bitmap
    }

    /** Horizon line that tilts with roll and moves with pitch. */
    fun drawInclinometer(pitch: Float, roll: Float): Bitmap {
        val size = STD_SIZE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val c = size / 2f
        val known = !pitch.isNaN() && !roll.isNaN()
        val steep = known && (kotlin.math.abs(roll) > 25f || kotlin.math.abs(pitch) > 30f)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#15161A") }
        canvas.drawCircle(c, c, c - 2f, fill)

        canvas.save()
        canvas.clipPath(Path().apply { addCircle(c, c, c - 8f, Path.Direction.CW) })
        if (known) {
            // The truck stays still on screen, so the ground turns the opposite way.
            canvas.rotate(-roll, c, c)
            val horizon = c + pitch.coerceIn(-45f, 45f) * 2f
            fill.color = Color.parseColor("#4E3B24")
            canvas.drawRect(-c, horizon, size + c, size + c * 2, fill)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD600"); strokeWidth = 4f }
            canvas.drawLine(-c, horizon, size + c, horizon, line)
        }
        canvas.restore()

        val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (steep) "#FF1744" else "#00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawCircle(c, c, c - 6f, bezel)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("PITCH " + if (known) Units.whole(pitch) + "°" else Units.NO_DATA, c, c - 14f, text)
        canvas.drawText("ROLL " + if (known) Units.whole(roll) + "°" else Units.NO_DATA, c, c + 36f, text)
        return bitmap
    }
}

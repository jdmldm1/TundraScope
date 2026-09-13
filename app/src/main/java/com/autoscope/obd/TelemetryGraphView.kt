package com.autoscope.obd

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

class TelemetryGraphView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val maxPoints = 150
    private val rpmData = mutableListOf<Float>()
    private val speedData = mutableListOf<Float>()

    private val rpmPaint = Paint().apply { color = Color.parseColor("#FF5252"); strokeWidth = 6f; style = Paint.Style.STROKE; isAntiAlias = true }
    private val speedPaint = Paint().apply { color = Color.parseColor("#00BCD4"); strokeWidth = 6f; style = Paint.Style.STROKE; isAntiAlias = true }
    private val gridPaint = Paint().apply { color = Color.parseColor("#33FFFFFF"); strokeWidth = 2f; style = Paint.Style.STROKE }

    fun addData(rpm: Float, speed: Float) {
        rpmData.add(rpm)
        speedData.add(speed)
        if (rpmData.size > maxPoints) rpmData.removeAt(0)
        if (speedData.size > maxPoints) speedData.removeAt(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        for (i in 1..4) canvas.drawLine(0f, h * i / 5, w, h * i / 5, gridPaint)
        for (i in 1..9) canvas.drawLine(w * i / 10, 0f, w * i / 10, h, gridPaint)

        if (rpmData.isEmpty()) return

        val dx = w / (maxPoints - 1).coerceAtLeast(1)
        
        var prevX = 0f
        var prevY = h - (rpmData[0] / 8000f * h)
        for (i in 1 until rpmData.size) {
            val x = i * dx
            val y = h - (rpmData[i] / 8000f * h)
            canvas.drawLine(prevX, prevY, x, y, rpmPaint)
            prevX = x
            prevY = y
        }

        prevX = 0f
        prevY = h - (speedData[0] / 140f * h)
        for (i in 1 until speedData.size) {
            val x = i * dx
            val y = h - (speedData[i] / 140f * h)
            canvas.drawLine(prevX, prevY, x, y, speedPaint)
            prevX = x
            prevY = y
        }
    }
}

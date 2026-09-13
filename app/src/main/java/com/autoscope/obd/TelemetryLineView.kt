package com.autoscope.obd

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.graphics.Path

class TelemetryLineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        strokeWidth = 3f
        style = Paint.Style.STROKE
        alpha = 200
        setShadowLayer(8f, 0f, 0f, Color.parseColor("#00B8D4"))
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD600")
        style = Paint.Style.FILL
        setShadowLayer(10f, 0f, 0f, Color.parseColor("#FFD600"))
    }

    data class Connection(val gaugeId: Int, val targetPctX: Float, val targetPctY: Float, var color: Int = android.graphics.Color.parseColor("#00E5FF"))

    private val connections = mutableListOf<Connection>()
    private var parentView: View? = null

    fun setConnections(parent: View, conns: List<Connection>) {
        this.parentView = parent
        this.connections.clear()
        this.connections.addAll(conns)
        invalidate()
    }

    fun updateLineColor(gaugeId: Int, color: Int) {
        val conn = connections.find { it.gaugeId == gaugeId }
        if (conn != null && conn.color != color) {
            conn.color = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val parent = parentView ?: return
        
        for (conn in connections) {
            val gauge = parent.findViewById<View>(conn.gaugeId) ?: continue
            
            val startX = gauge.x + gauge.width / 2f
            val startY = gauge.y + gauge.height / 2f
            
            val targetX = width * conn.targetPctX
            val targetY = height * conn.targetPctY
            
            val path = Path()
            path.moveTo(startX, startY)
            
            // Tech-style angled line
            val midX = startX + (targetX - startX) * 0.5f
            path.lineTo(midX, startY)
            path.lineTo(targetX, targetY)
            
            canvas.drawPath(path, linePaint)
            canvas.drawCircle(targetX, targetY, 6f, dotPaint)
            canvas.drawCircle(targetX, targetY, 14f, linePaint)
        }
    }
}

package com.autoscope.obd

import android.graphics.*

object WireframeRenderer {
    private val neonBlue = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 3f
        setShadowLayer(15f, 0f, 0f, Color.parseColor("#00B8D4"))
    }
    
    private val neonOrange = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9800")
        style = Paint.Style.STROKE
        strokeWidth = 3f
        setShadowLayer(15f, 0f, 0f, Color.parseColor("#F57C00"))
    }

    private val dimBlue = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B1924")
        style = Paint.Style.FILL
    }

    fun drawPowertrainMockup(): Bitmap {
        val bmp = Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        
        // 2020 Tundra CrewMax Side Profile (Facing Left)
        val path = Path()
        path.moveTo(180f, 400f) // Bottom front bumper
        path.lineTo(70f, 400f) // Lower bumper
        path.lineTo(60f, 320f) // Bumper corner
        path.lineTo(65f, 230f) // Grille start
        path.lineTo(80f, 210f) // Hood start (tall flat front)
        path.lineTo(240f, 190f) // Hood slope
        path.lineTo(360f, 80f) // Steep windshield
        path.lineTo(580f, 85f) // CrewMax long roof
        path.lineTo(620f, 210f) // Rear cab window
        path.lineTo(880f, 210f) // Bed rails
        path.lineTo(890f, 380f) // Tailgate corner
        path.lineTo(850f, 400f) // Rear bumper step
        path.lineTo(790f, 400f) // Back wheel well start
        path.arcTo(RectF(630f, 300f, 790f, 460f), 0f, -180f, false) // Rear wheel arch
        path.lineTo(350f, 400f) // Side sill / cab bottom
        path.arcTo(RectF(190f, 300f, 350f, 460f), 0f, -180f, false) // Front wheel arch
        path.close()
        
        canvas.drawPath(path, dimBlue)
        canvas.drawPath(path, neonBlue)
        
        // Tundra Headlight Notch detail
        val light = Path()
        light.moveTo(65f, 230f)
        light.lineTo(120f, 230f)
        light.lineTo(110f, 260f)
        light.lineTo(62f, 260f)
        canvas.drawPath(light, neonBlue)
        
        // Wheels (TRD Pro style rugged circles)
        canvas.drawCircle(270f, 380f, 55f, neonBlue)
        canvas.drawCircle(270f, 380f, 40f, neonBlue) // inner rim
        canvas.drawCircle(710f, 380f, 55f, neonBlue)
        canvas.drawCircle(710f, 380f, 40f, neonBlue)
        
        // V8 Engine Block (Glowing Orange)
        val engine = RectF(160f, 230f, 260f, 340f)
        canvas.drawRoundRect(engine, 10f, 10f, neonOrange)
        
        // Transmission (AB60E silhouette)
        val trans = Path()
        trans.moveTo(260f, 260f)
        trans.lineTo(440f, 290f)
        trans.lineTo(440f, 320f)
        trans.lineTo(260f, 340f)
        trans.close()
        canvas.drawPath(trans, neonOrange)
        
        return bmp
    }

    fun drawChassisMockup(): Bitmap {
        val bmp = Bitmap.createBitmap(1000, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        
        // Top-down 2020 Tundra CrewMax (Facing Left)
        
        // 1. Bed (slightly narrower than cab)
        val bed = RectF(580f, 180f, 880f, 420f)
        canvas.drawRoundRect(bed, 10f, 10f, dimBlue)
        canvas.drawRoundRect(bed, 10f, 10f, neonBlue)
        
        // 2. Cab (CrewMax is wide and spacious)
        val cab = RectF(300f, 150f, 600f, 450f)
        canvas.drawRoundRect(cab, 25f, 25f, dimBlue)
        canvas.drawRoundRect(cab, 25f, 25f, neonBlue)
        
        // 3. Hood (tapering slightly)
        val hood = Path()
        hood.moveTo(300f, 160f)
        hood.lineTo(130f, 180f)
        hood.lineTo(130f, 420f)
        hood.lineTo(300f, 440f)
        hood.close()
        canvas.drawPath(hood, dimBlue)
        canvas.drawPath(hood, neonBlue)
        
        // 4. Massive Front Grille/Bumper
        val bumper = RectF(100f, 170f, 140f, 430f)
        canvas.drawRoundRect(bumper, 8f, 8f, dimBlue)
        canvas.drawRoundRect(bumper, 8f, 8f, neonBlue)
        
        // 5. Side Mirrors (Tow mirrors style)
        canvas.drawRoundRect(RectF(330f, 110f, 370f, 160f), 8f, 8f, dimBlue)
        canvas.drawRoundRect(RectF(330f, 110f, 370f, 160f), 8f, 8f, neonBlue)
        canvas.drawRoundRect(RectF(330f, 440f, 370f, 490f), 8f, 8f, dimBlue)
        canvas.drawRoundRect(RectF(330f, 440f, 370f, 490f), 8f, 8f, neonBlue)
        
        // Tires (Highlighting TPMS targets in Orange)
        val tW = 80f
        val tH = 130f
        canvas.drawRoundRect(RectF(210f, 110f, 210f+tW, 110f+tH), 15f, 15f, dimBlue)
        canvas.drawRoundRect(RectF(210f, 110f, 210f+tW, 110f+tH), 15f, 15f, neonOrange) // FL
        
        canvas.drawRoundRect(RectF(690f, 110f, 690f+tW, 110f+tH), 15f, 15f, dimBlue)
        canvas.drawRoundRect(RectF(690f, 110f, 690f+tW, 110f+tH), 15f, 15f, neonOrange) // RL
        
        canvas.drawRoundRect(RectF(210f, 490f-tH, 210f+tW, 490f), 15f, 15f, dimBlue)
        canvas.drawRoundRect(RectF(210f, 490f-tH, 210f+tW, 490f), 15f, 15f, neonOrange) // FR
        
        canvas.drawRoundRect(RectF(690f, 490f-tH, 690f+tW, 490f), 15f, 15f, dimBlue)
        canvas.drawRoundRect(RectF(690f, 490f-tH, 690f+tW, 490f), 15f, 15f, neonOrange) // RR
        
        return bmp
    }

    fun drawExhaustMockup(): Bitmap {
        val bmp = Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        
        // Air Box (TRD Intake Box)
        val airBox = RectF(60f, 210f, 150f, 290f)
        canvas.drawRoundRect(airBox, 10f, 10f, neonBlue)
        
        // Intake tube
        canvas.drawLine(150f, 250f, 260f, 250f, neonBlue) 
        
        // 5.7L V8 Block (Top Down profile)
        val engine = RectF(260f, 150f, 420f, 350f)
        canvas.drawRoundRect(engine, 20f, 20f, dimBlue)
        canvas.drawRoundRect(engine, 20f, 20f, neonBlue)
        
        // Headers & Exhaust (True Dual for Tundra)
        val dualPaint = Paint(neonOrange).apply { strokeWidth = 5f }
        
        // Bank 1 (Top)
        canvas.drawLine(420f, 200f, 480f, 200f, dualPaint)
        canvas.drawRoundRect(RectF(480f, 180f, 580f, 220f), 20f, 20f, dualPaint) // Cat 1
        canvas.drawLine(580f, 200f, 920f, 200f, dualPaint)
        
        // Bank 2 (Bottom)
        canvas.drawLine(420f, 300f, 480f, 300f, dualPaint)
        canvas.drawRoundRect(RectF(480f, 280f, 580f, 320f), 20f, 20f, dualPaint) // Cat 2
        canvas.drawLine(580f, 300f, 920f, 300f, dualPaint)
        
        return bmp
    }
}

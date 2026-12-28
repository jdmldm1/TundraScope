package com.autoscope.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEngineTest {
    private val engine = AlertEngine()
    private fun at(sec: Int, pan: Float = 180f, tc: Float = 190f, coolant: Float = 195f, tow: Boolean = false) =
        engine.evaluate(sec * 1000L, pan, tc, coolant, tow, metric = false)

    @Test
    fun `the most serious alert wins`() {
        assertNull(at(0))
        assertEquals("pan_warm", at(1, pan = 214f)!!.id)
        assertEquals("converter", at(2, pan = 214f, tc = 240f)!!.id)
        assertEquals("pan_critical", at(3, pan = 224f, tc = 240f, coolant = 230f)!!.id)
    }

    @Test
    fun `an alert holds until the temperature clearly drops`() {
        assertNotNull(at(0, coolant = 226f))
        assertNotNull(at(1, coolant = 223f))
        assertNull(at(2, coolant = 220f))
        assertNull(at(3, coolant = 224f))
    }

    @Test
    fun `missing data never raises an alert`() {
        assertNull(at(0, pan = Float.NaN, tc = Float.NaN, coolant = Float.NaN, tow = true))
    }

    @Test
    fun `tow mode warns before the limit when heating quickly`() {
        var alert: Alert? = null
        for (s in 0..90) alert = at(s, pan = 192f + s * 0.1f, tow = true) // 6 degrees a minute
        assertEquals("pan_rising", alert!!.id)
        assertEquals(6f, engine.panRisePerMinute, 0.1f)
        assertTrue(alert.text, "6°F/MIN" in alert.text && "3 MIN" in alert.text)
    }

    @Test
    fun `the early warning needs tow mode and a real trend`() {
        for (s in 0..90) assertNull(at(s, pan = 192f + s * 0.1f))
        engine.reset()
        for (s in 0..90) assertNull(at(s, pan = 200f + (s % 2), tow = true)) // noise around a steady value
    }

    @Test
    fun `dismissing hides one alert but not a worse one`() {
        val warm = at(0, pan = 214f)!!
        engine.dismiss(warm.id, 0)
        assertNull(at(10, pan = 215f))
        assertEquals("pan_critical", at(20, pan = 225f)!!.id)
        assertEquals("pan_warm", at(301, pan = 214f)!!.id)
    }

    @Test
    fun `a dismissed warning returns if it clears and comes back`() {
        val hot = at(0, coolant = 230f)!!
        engine.dismiss(hot.id, 0)
        assertNull(at(5, coolant = 230f))
        assertNull(at(10, coolant = 200f))
        assertNotNull(at(15, coolant = 230f))
    }

    @Test
    fun `a cold transmission reading on a hot engine is questioned`() {
        for (s in 0..600 step 10) assertNull(at(s, pan = 10f))
        assertEquals("pan_implausible", at(610, pan = 10f)!!.id)
    }

    @Test
    fun `dismissing the overheat warning doesn't bring up a milder one for the same reading`() {
        val engine = AlertEngine()
        fun at(ms: Long, pan: Float) = engine.evaluate(ms, pan, 200f, 195f, towMode = true, metric = false)
        assertEquals("pan_critical", at(0, 224f)!!.id)
        engine.dismiss("pan_critical", 0)
        assertNull(at(1_000, 224f))
        assertEquals("comes back while still hot", "pan_critical", at(301_000, 224f)!!.id)
    }

    @Test
    fun `dismissing a mild warning still lets the overheat one through`() {
        val engine = AlertEngine()
        fun at(ms: Long, pan: Float) = engine.evaluate(ms, pan, 200f, 195f, towMode = false, metric = false)
        assertEquals("pan_warm", at(0, 214f)!!.id)
        engine.dismiss("pan_warm", 0)
        assertNull(at(1_000, 214f))
        assertEquals("pan_critical", at(2_000, 224f)!!.id)
    }

    @Test
    fun `launch timer interpolates the 60 mph crossing`() {
        val t0 = 1_790_000_000_000 // a real clock value, too big for a Float to hold exactly
        val timer = LaunchTimer()
        timer.update(t0, 0f)
        timer.update(t0 + 1_000, 0f)
        for (s in 2..7) timer.update(t0 + s * 1000L, (s - 1) * 9f)
        assertTrue(timer.isTiming)
        timer.update(t0 + 8_000, 66f) // 54 to 66 mph over this second, so 60 is halfway
        assertEquals(6.5f, timer.elapsed, 0.01f)
        assertEquals(6.5f, timer.best!!, 0.01f)
    }

    @Test
    fun `launch timer re-arms and ignores rolling starts`() {
        val timer = LaunchTimer()
        timer.update(0, 30f)
        timer.update(1_000, 70f)
        assertNull(timer.best)
        timer.update(2_000, 0f)
        timer.update(3_000, 10f)
        timer.update(4_000, 0f)
        assertEquals(false, timer.isTiming)
        assertNull(timer.best)
    }

    @Test
    fun `launch timer ignores a stop and a highway speed on either side of a dropout`() {
        val timer = LaunchTimer()
        timer.update(0, 0f)
        timer.update(20_000, 70f)
        assertNull(timer.best)
        assertEquals(false, timer.isTiming)
    }
}

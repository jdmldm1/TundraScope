package com.autoscope.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripTest {
    private fun sample(
        mph: Float = 60f, rpm: Float = 1800f, maf: Float = 34.29f, pan: Float = 190f, coolant: Float = 195f,
        ltft: Float = 1f, volts: Float = 14f
    ) = TripAccumulator.Sample(mph, rpm, maf, pan, 195f, coolant, ltft, volts, 0f)

    private fun drive(
        id: Long, coolant: Float = 195f, crank: Float = 11f, miles: Double = 20.0, gallons: Double = 1.25,
        towed: Boolean = false, pan: Float = 190f, ltft: Float = 1f
    ) = TripSummary(id, id * 1_000_000, id * 1_000_000 + 1_800_000, false, towed, miles, gallons,
        200f, 205f, 200f, 0, 1f, pan, coolant, ltft, crank)

    @Test
    fun `an hour at 60 mph is 60 miles`() {
        val trip = TripAccumulator(0)
        for (s in 0..3600) trip.add(s * 1000L, sample())
        assertEquals(60.0, trip.miles, 0.02)
        assertEquals(3.0, trip.gallons, 0.01) // 34.29 g/s is 3 gallons an hour
        assertEquals(20f, trip.summary().mpg, 0.1f)
    }

    @Test
    fun `slow driving still counts`() {
        val trip = TripAccumulator(0)
        for (tick in 0..36_000) trip.add(tick * 100L, sample(mph = 5f))
        assertEquals(5.0, trip.miles, 0.01)
    }

    @Test
    fun `a dropped connection doesn't invent miles`() {
        val trip = TripAccumulator(0)
        trip.add(1_000, sample())
        assertEquals(0.0, trip.add(61_000, sample()), 0.0)
        assertEquals(0.0, trip.add(62_000, sample(mph = Float.NaN)), 0.0)
    }

    @Test
    fun `cranking voltage is the lowest seen before the engine runs`() {
        val trip = TripAccumulator(0)
        trip.add(100, sample(mph = 0f, rpm = 0f, volts = 12.6f))
        trip.add(200, sample(mph = 0f, rpm = 180f, volts = 10.1f))
        trip.add(300, sample(mph = 0f, rpm = 900f, volts = 9f)) // running, so not cranking
        assertEquals(10.1f, trip.summary().crankVolts, 0.001f)
    }

    @Test
    fun `time above the hot limit is counted`() {
        val trip = TripAccumulator(0)
        for (s in 0..60) trip.add(s * 1000L, sample(pan = if (s > 30) 215f else 200f))
        assertEquals(30, trip.summary().hotSeconds)
    }

    @Test
    fun `health needs some history before judging`() {
        val few = (1L..4L).map { drive(it) }
        assertTrue(HealthAnalysis.analyze(drive(9, coolant = 215f), few, false).isEmpty())
    }

    @Test
    fun `health flags a clear change and ignores normal variation`() {
        val past = (1L..8L).map { drive(it, coolant = 194f + it % 3) }
        assertTrue(HealthAnalysis.analyze(drive(9, coolant = 198f), past, false).isEmpty())
        val findings = HealthAnalysis.analyze(drive(9, coolant = 212f), past, false)
        assertEquals(1, findings.size)
        assertTrue(findings[0], findings[0].startsWith("Coolant while cruising is 212°F"))
    }

    @Test
    fun `towing is only compared with towing`() {
        val normal = (1L..8L).map { drive(it, pan = 185f) }
        assertTrue(HealthAnalysis.analyze(drive(9, towed = true, pan = 210f), normal, false).isEmpty())
        assertEquals(1, HealthAnalysis.analyze(drive(9, pan = 210f), normal, false).size)
    }

    @Test
    fun `a weak battery is flagged without history`() {
        assertTrue(HealthAnalysis.analyze(drive(1, crank = 9.1f), emptyList(), false).single().startsWith("Battery dropped to 9.1 V"))
    }

    @Test
    fun `range uses fuel left and recent economy`() {
        val mpg = HealthAnalysis.typicalMpg(listOf(drive(1), drive(2)))
        assertEquals(16f, mpg, 0.01f)
        assertEquals(304f, HealthAnalysis.milesToEmpty(50f, 38f, mpg), 0.1f)
        assertTrue(HealthAnalysis.typicalMpg(emptyList()).isNaN())
    }

    @Test
    fun `tilt matches how the truck leans`() {
        val s = (9.81 * Math.sin(Math.toRadians(20.0))).toFloat()
        val c = (9.81 * Math.cos(Math.toRadians(20.0))).toFloat()
        assertEquals(20f, Tilt.fromGravity(-s, c, 0f).roll, 0.01f)  // right side low
        assertEquals(20f, Tilt.fromGravity(0f, c, -s).pitch, 0.01f) // nose up
        assertEquals(0f, Tilt.fromGravity(0f, 9.81f, 0f).pitch, 0.01f)
    }
}

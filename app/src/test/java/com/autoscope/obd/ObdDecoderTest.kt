package com.autoscope.obd

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdDecoderTest {

    private val delta = 0.01f

    @Test
    fun `payload ignores spaces, echoes and line breaks`() {
        assertArrayEquals(intArrayOf(0x1A, 0xF8), ObdDecoder.payload("010C\r41 0C 1A F8 \r\r", "410C", 2))
    }

    @Test
    fun `payload is null when the header is missing or the response is truncated`() {
        assertNull(ObdDecoder.payload("NO DATA", "410C", 2))
        assertNull(ObdDecoder.payload("41 0C 1A", "410C", 2))
        assertNull(ObdDecoder.payload("", "410C", 2))
    }

    @Test
    fun `rpm is (256A + B) over 4`() {
        assertEquals(1726f, ObdDecoder.decode(Sensor.RPM, "41 0C 1A F8")!!, delta) // SAE J1979 example: 0x1AF8 / 4
        assertEquals(0f, ObdDecoder.decode(Sensor.RPM, "41 0C 00 00")!!, delta)
        assertEquals(16383.75f, ObdDecoder.decode(Sensor.RPM, "41 0C FF FF")!!, delta)
    }

    @Test
    fun `speed converts km per hour to mph`() {
        assertEquals(0f, ObdDecoder.decode(Sensor.SPEED, "41 0D 00")!!, delta)
        assertEquals(62.1371f, ObdDecoder.decode(Sensor.SPEED, "41 0D 64")!!, delta) // 100 km/h
    }

    @Test
    fun `coolant is offset by 40 C and returned in Fahrenheit`() {
        assertEquals(194f, ObdDecoder.decode(Sensor.COOLANT, "41 05 82")!!, delta) // 90 C
        assertEquals(-40f, ObdDecoder.decode(Sensor.COOLANT, "41 05 00")!!, delta) // -40 C == -40 F
    }

    @Test
    fun `load and fuel level scale 0-255 to a percentage`() {
        assertEquals(0f, ObdDecoder.decode(Sensor.LOAD, "41 04 00")!!, delta)
        assertEquals(100f, ObdDecoder.decode(Sensor.LOAD, "41 04 FF")!!, delta)
        assertEquals(50.2f, ObdDecoder.decode(Sensor.FUEL_LEVEL, "41 2F 80")!!, 0.05f)
    }

    @Test
    fun `manifold pressure converts kPa to psi`() {
        assertEquals(14.5038f, ObdDecoder.decode(Sensor.MANIFOLD, "41 0B 64")!!, delta) // 100 kPa
    }

    @Test
    fun `a response for a different PID does not decode`() {
        assertNull(ObdDecoder.decode(Sensor.RPM, "41 0D 64"))
        assertNull(ObdDecoder.decode(Sensor.COOLANT, "41 0C 1A F8"))
    }

    @Test
    fun `gear estimate follows the speed bands and is marked as an estimate`() {
        val none = Float.NaN
        assertEquals("Park/Stop", ObdDecoder.gearText(none, 0f))
        assertEquals("~1st", ObdDecoder.gearText(none, 5f))
        assertEquals("~2nd", ObdDecoder.gearText(none, 14f))
        assertEquals("~3rd", ObdDecoder.gearText(none, 30f))
        assertEquals("~4th", ObdDecoder.gearText(none, 40f))
        assertEquals("~5th", ObdDecoder.gearText(none, 50f))
        assertEquals("~6th OD", ObdDecoder.gearText(none, 70f))
    }

    @Test
    fun `the gear the transmission reports beats the estimate`() {
        assertEquals("4th", ObdDecoder.gearText(4f, 65f)) // held in 4th by tow/haul on a hill
        assertEquals("6th OD", ObdDecoder.gearText(6f, 45f))
        assertEquals("Park/Stop", ObdDecoder.gearText(1f, 0f))
    }

    @Test
    fun `gear is unknown without a speed`() {
        assertEquals("--", ObdDecoder.gearText(4f, Float.NaN))
    }

    @Test
    fun `multi-frame replies are joined and padding is trimmed`() {
        assertEquals(listOf("410C1AF80D6404801120100190"), ObdDecoder.messages("00D\r0:410C1AF80D64\r1:04801120100190\r"))
        assertEquals(listOf("410C1AF80D640480"), ObdDecoder.messages("008\r0:410C1AF80D64\r1:0480AAAAAAAAAA"))
    }

    @Test
    fun `replies from two modules stay separate`() {
        assertEquals(listOf("410000000001", "410000000002"), ObdDecoder.messages("SEARCHING...\r41 00 00 00 00 01\r41 00 00 00 00 02"))
    }

    @Test
    fun `a combined reply decodes every sensor and stops at anything unexpected`() {
        val wanted = listOf(Sensor.RPM, Sensor.SPEED, Sensor.LOAD)
        val values = ObdDecoder.decodeBatch("008\r0:410C1AF80D64\r1:04FF0000000000", wanted)
        assertEquals(1726f, values[Sensor.RPM]!!, delta)
        assertEquals(62.1371f, values[Sensor.SPEED]!!, delta)
        assertEquals(100f, values[Sensor.LOAD]!!, delta)
        assertEquals(setOf(Sensor.RPM), ObdDecoder.decodeBatch("410C1AF89900", wanted).keys)
    }

    @Test
    fun `supported PIDs are read from the bitmask`() {
        assertEquals(
            setOf("01", "03", "04", "05", "06", "07", "0C", "0D", "0E", "0F", "10", "11", "13", "15", "1C", "1F", "20"),
            ObdDecoder.supportedPids("4100BE1FA813", 0)
        )
        assertTrue(ObdDecoder.supportedPids("NO DATA", 0).isEmpty())
    }

    @Test
    fun `newer standard sensors follow SAE J1979`() {
        fun read(sensor: Sensor, reply: String) = ObdDecoder.decode(sensor, reply)!!
        assertEquals(14.63f, read(Sensor.AIR_FUEL_B1, "41247F6667E1"), delta) // recorded from a 2021 Tundra, 0.995 lambda
        assertEquals(0.72f, read(Sensor.TORQUE, "4162C5"), delta)             // recorded: 72% of reference
        assertEquals(0f, read(Sensor.TORQUE, "41627D"), delta)
        assertEquals(19_883f, read(Sensor.CODES_CLEARED, "41317CFF"), 5f)      // recorded: 31,999 km
        assertEquals(0.7f, read(Sensor.O2_REAR_B1, "41158CFF"), delta)
        assertEquals(13.9f, read(Sensor.ECU_VOLTS, "4142364C"), delta)
        assertEquals(1_472f, read(Sensor.CATALYST_REAR_B2, "413F20D0"), delta) // 800 C
        assertEquals(60_000f, read(Sensor.ODOMETER, "41A6000EBBE6"), 1f)       // 96,560.6 km
        assertEquals(1f, read(Sensor.FUEL_RATE, "419D00270027"), 0.02f)        // 0.78 g/s is a gallon an hour
        assertEquals(-3.125f, read(Sensor.LTFT_B2, "41097C"), delta)
    }

    @Test
    fun `new kinds of reading show sensible units`() {
        assertEquals("401 lb-ft", Units.text(Quantity.TORQUE, 401f, false))
        assertEquals("544 Nm", Units.text(Quantity.TORQUE, 401.23f, true))
        assertEquals("60,000 mi", Units.text(Quantity.DISTANCE, 60_000f, false))
        assertEquals("3.8 L/h", Units.text(Quantity.FUEL_RATE, 1f, true))
        assertEquals("4", Units.text(Quantity.GEAR, 4f, false))
        assertEquals("Locked", Units.text(Quantity.LOCKUP, 1f, false))
        assertEquals("Open", Units.text(Quantity.LOCKUP, 0f, false))
        assertEquals("--", Units.text(Quantity.LOCKUP, Float.NaN, false))
    }

    @Test
    fun `units convert for display and show missing data as dashes`() {
        assertEquals("212°F", Units.text(Quantity.TEMPERATURE, 212f, false))
        assertEquals("100°C", Units.text(Quantity.TEMPERATURE, 212f, true))
        assertEquals("100 KM/H", Units.text(Quantity.SPEED, 62.1371f, true))
        assertEquals("--", Units.text(Quantity.TEMPERATURE, Float.NaN, false))
    }

    @Test
    fun `values just below zero never show as minus zero`() {
        assertEquals("0%", Units.text(Quantity.PERCENT, -0.4f, false))
        assertEquals("-1%", Units.text(Quantity.PERCENT, -0.8f, false))
        assertEquals("0.0", Units.number(Quantity.ANGLE, -0.04f, false))
        assertEquals("0", Units.whole(-0.3f))
    }
}

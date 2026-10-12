package com.autoscope.obd

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        assertEquals(1726f, ObdDecoder.rpm("41 0C 1A F8")!!, delta) // SAE J1979 example: 0x1AF8 / 4
        assertEquals(0f, ObdDecoder.rpm("41 0C 00 00")!!, delta)
        assertEquals(16383.75f, ObdDecoder.rpm("41 0C FF FF")!!, delta)
    }

    @Test
    fun `speed converts km per hour to mph`() {
        assertEquals(0f, ObdDecoder.speedMph("41 0D 00")!!, delta)
        assertEquals(62.1371f, ObdDecoder.speedMph("41 0D 64")!!, delta) // 100 km/h
    }

    @Test
    fun `coolant is offset by 40 C and returned in Fahrenheit`() {
        assertEquals(194f, ObdDecoder.coolantF("41 05 82")!!, delta) // 90 C
        assertEquals(-40f, ObdDecoder.coolantF("41 05 00")!!, delta) // -40 C == -40 F
    }

    @Test
    fun `load and fuel level scale 0-255 to a percentage`() {
        assertEquals(0f, ObdDecoder.engineLoadPercent("41 04 00")!!, delta)
        assertEquals(100f, ObdDecoder.engineLoadPercent("41 04 FF")!!, delta)
        assertEquals(50.2f, ObdDecoder.fuelLevelPercent("41 2F 80")!!, 0.05f)
    }

    @Test
    fun `manifold pressure converts kPa to psi`() {
        assertEquals(14.5038f, ObdDecoder.manifoldPressurePsi("41 0B 64")!!, delta) // 100 kPa
    }

    @Test
    fun `a response for a different PID does not decode`() {
        assertNull(ObdDecoder.rpm("41 0D 64"))
        assertNull(ObdDecoder.coolantF("41 0C 1A F8"))
    }

    @Test
    fun `gear estimate follows the speed bands`() {
        assertEquals("Park/Stop", ObdDecoder.gearForMph(0f))
        assertEquals("1st", ObdDecoder.gearForMph(5f))
        assertEquals("2nd", ObdDecoder.gearForMph(14f))
        assertEquals("3rd", ObdDecoder.gearForMph(30f))
        assertEquals("4th", ObdDecoder.gearForMph(40f))
        assertEquals("5th", ObdDecoder.gearForMph(50f))
        assertEquals("6th OD", ObdDecoder.gearForMph(70f))
    }
}

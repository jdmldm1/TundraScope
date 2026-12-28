package com.autoscope.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private fun codes(reply: String, can: Boolean = true, status: CodeStatus = CodeStatus.STORED) =
        DtcDecoder.codes(reply, status, can).map { it.code }

    @Test
    fun `every code family decodes`() {
        assertEquals("P0420", DtcDecoder.code(0x04, 0x20))
        assertEquals("C1201", DtcDecoder.code(0x52, 0x01))
        assertEquals("B1234", DtcDecoder.code(0x92, 0x34))
        assertEquals("U0100", DtcDecoder.code(0xC1, 0x00))
        assertEquals("P2714", DtcDecoder.code(0x27, 0x14))
    }

    @Test
    fun `the CAN count byte is not mistaken for a code`() {
        assertEquals(listOf("P0420", "P0705"), codes("43 02 04 20 07 05"))
        assertEquals(emptyList<String>(), codes("43 00"))
    }

    @Test
    fun `older protocols have no count byte and pad with zeros`() {
        assertEquals(listOf("P0420"), codes("43 04 20 00 00 00 00", can = false))
    }

    @Test
    fun `long lists arrive over several frames`() {
        assertEquals(listOf("P0171", "P0174", "P0300"), codes("008\r0:430301710174\r1:03000000000000"))
    }

    @Test
    fun `pending and permanent replies are told apart`() {
        assertEquals(listOf("P0711"), codes("47010711", status = CodeStatus.PENDING))
        assertEquals(emptyList<String>(), codes("47010711", status = CodeStatus.STORED))
        assertEquals(listOf("P0420"), codes("4A010420", status = CodeStatus.PERMANENT))
    }

    @Test
    fun `readiness reports the light, count and unfinished monitors`() {
        // Light on with 1 code. Catalyst and O2 sensor supported, catalyst incomplete.
        val r = DtcDecoder.readiness("41 01 81 07 21 01")!!
        assertTrue(r.checkEngineLight)
        assertEquals(1, r.codeCount)
        assertEquals(listOf("Catalyst"), r.monitors.filter { !it.complete }.map { it.name })
        assertFalse(r.ready)
    }
}

package com.autoscope.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun `codes from other modules decode in both layouts`() {
        assertEquals(listOf("C1201", "C0205"), DtcDecoder.moduleCodes("530252014205"))
        assertEquals(listOf("C1201-13"), DtcDecoder.moduleCodes("59020D52011308"))
        for (none in listOf("5300", "59020D")) assertEquals(none, emptyList<String>(), DtcDecoder.moduleCodes(none))
        assertEquals("a \"please wait\" may come first", listOf("C1201"), DtcDecoder.moduleCodes("7F1378\r53015201"))
    }

    @Test
    fun `an unfamiliar reply is never read as no codes`() {
        val unclear = listOf("", "NO DATA", "?", "7F1811", "53", "58", "5800", "5380", "538000", "5301520", "53025201", "53010000", "5902", "59020D52", "59010D01", "6100")
        for (reply in unclear) assertNull(reply, DtcDecoder.moduleCodes(reply))
    }

    @Test
    fun `the summary keeps no codes, no answer and unreadable apart`() {
        val abs = VehicleModule("ABS", "7B0")
        fun summary(vararg replies: String) =
            ModuleScan(listOf(ModuleResult(abs, replies.map { "13" to it })), null, demo = false, timeMs = 0).summary()
        assertTrue(summary("7F1311", "5300").contains("No codes reported"))
        assertTrue(summary("NO DATA", "NO DATA").contains("No answer"))
        assertTrue(summary("7F1311", "7F1911").contains("Couldn't read codes"))
        assertTrue(summary("This adapter doesn't support ATFCSM1").contains("No answer"))
        for (s in listOf(summary("NO DATA"), summary("7F1311"), summary("5380"))) assertFalse(s, s.contains("No codes"))
        assertTrue("codes from any way of asking win", summary("5300", "530142 05").contains("C0205  Left Front Wheel"))
    }

    @Test
    fun `replies from the real truck decode`() {
        // Scanned on 2026-12-28.
        assertEquals(listOf("B1442"), DtcDecoder.moduleCodes("53019442"))
        assertEquals(listOf("B1324", "B15DB"), DtcDecoder.moduleCodes("5302932495DB"))
        assertEquals(emptyList<String>(), DtcDecoder.moduleCodes("590239"))
        val climate = ModuleResult(VehicleModule("Climate control", "7C4"), listOf("1380" to "53019442", "1381" to "5300", "19020D" to "7F1911"))
        assertEquals("an empty list elsewhere must not hide a code", listOf("B1442"), climate.codes)
        val radar = ModuleResult(VehicleModule("Front radar", "750", "0F"), listOf("1380" to "7F1311", "1381" to "7F1311", "19020D" to "7F1911"))
        assertNull(radar.codes)
    }

    @Test
    fun `the scan covers each address once and leaves the engine side alone`() {
        val all = VehicleModule.KNOWN + VehicleModule.UNKNOWN
        assertEquals(all.size, all.map { it.address }.toSet().size)
        assertTrue(all.none { it.header.startsWith("7E") || it.header == "7DF" })
        assertTrue("750 always needs its extra byte", all.filter { it.header == "750" }.all { it.sub.length == 2 })
        for (request in ModuleResult.REQUESTS) assertTrue(request, request.take(2) in listOf("13", "19"))
    }

    @Test
    fun `readiness reports the light and unfinished monitors`() {
        // Light on with 1 code. Catalyst and O2 sensor supported, catalyst incomplete.
        val r = DtcDecoder.readiness("41 01 81 07 21 01")!!
        assertTrue(r.checkEngineLight)
        assertEquals(listOf("Catalyst"), r.monitors.filter { !it.complete }.map { it.name })
    }
}

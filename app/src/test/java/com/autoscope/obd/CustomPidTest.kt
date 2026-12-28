package com.autoscope.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomPidTest {
    private fun eval(text: String, vararg data: Int) = Formula.parse(text).getOrThrow().evaluate(data)
    private val pan = CustomPid.DEFAULTS.first { it.id == "trans_pan" }

    @Test
    fun `formulas follow normal precedence`() {
        assertEquals(14.0, eval("2+3*4")!!, 1e-9)
        assertEquals(20.0, eval("(2+3)*4")!!, 1e-9)
        assertEquals(-5.0, eval("-A+B/2", 10, 10)!!, 1e-9)
        assertEquals(1.0, eval("8/4/2")!!, 1e-9)
        assertEquals(1.0, eval("5-3-1")!!, 1e-9)
    }

    @Test
    fun `bad formulas explain themselves instead of crashing`() {
        for (bad in listOf("", "2+", "(A", "AB", "A%2", "1.2.3", "A)")) {
            assertNotNull(bad, Formula.parse(bad).exceptionOrNull()?.message)
        }
        assertNull(eval("C", 1, 2)) // byte not in the reply
        assertNull(eval("1/0"))
    }

    @Test
    fun `published transmission formulas agree`() {
        // Two independently posted forms: one gives Celsius, the other Fahrenheit.
        for (celsius in listOf(20, 80, 100, 130)) {
            val a = celsius + 40
            val fromC = eval("(A*256+B)/256-40", a, 0)!! * 9 / 5 + 32
            val fromF = eval("((A*256+B)*(7/100)-400)/10", a, 0)!!
            assertEquals(fromC, fromF, 1.5)
        }
    }

    @Test
    fun `transmission reply decodes to a sensible temperature`() {
        val value = pan.evaluate("6182 7800 8200")!! // 0x78 = 120 -> 80 C
        assertEquals(80f, value, 0.01f)
        assertEquals(176f, pan.targetValue(value)!!, 0.01f)
    }

    @Test
    fun `replies to other requests and impossible values are rejected`() {
        assertNull(pan.evaluate("7F2112"))
        assertNull(pan.evaluate("NO DATA"))
        assertNull(pan.targetValue(1160f))
    }

    @Test
    fun `built-in sensors are valid`() {
        for (pid in CustomPid.DEFAULTS) assertNull(pid.name, pid.problem())
    }

    @Test
    fun `requests that could change the vehicle are refused`() {
        for (request in listOf("0400", "2E1234", "3101", "1101", "2F0101", "2701", "3B01", "1003")) {
            assertTrue(request, pan.copy(request = request).problem()!!.startsWith("Only read"))
        }
        assertNotNull(pan.copy(before = "ATSH7E0;04").problem())
        assertNotNull(pan.copy(before = "ATPP2CSV81").problem())
    }
}

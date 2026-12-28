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

    /**
     * Replies recorded from 2021 Tundras by the OBDb project (https://github.com/OBDb/Toyota-Tundra,
     * CC BY-SA 4.0), rewritten the way an adapter prints them with headers off.
     */
    @Test
    fun `recorded 2021 Tundra replies decode to sensible values`() {
        fun read(id: String, reply: String): Float? {
            val pid = CustomPid.DEFAULTS.single { it.id == id }
            return pid.evaluate(reply)?.let(pid::targetValue)
        }
        assertEquals(180.5f, read("trans_pan", "61827A808160")!!, 0.1f)
        assertEquals(192.9f, read("trans_tc", "61827A808160")!!, 0.1f)
        assertEquals(4f, read("gear", "6185048018")!!, 0f)
        assertEquals(1f, read("lockup", "6185048018")!!, 0f)
        assertEquals(6f, read("gear", "6185060010")!!, 0f)
        assertEquals(0f, read("lockup", "6185060010")!!, 0f)
        assertEquals(900f, read("turbine", "61811200")!!, 0f)
        val hot = "023\r0:615100000300\r1:01000083466E7B\r2:3C3C0000166902\r3:28001780008F49\r4:80098000803100\r5:00000000000000"
        assertEquals(158f, read("oil", hot)!!, 0f)
        val cold = "023\r0:615100000301\r1:01001673332E58\r2:2B2F04A42FF403\r3:EC000080528F96\r4:80008000826200\r5:00000000000000"
        assertEquals(42.8f, read("oil", cold)!!, 0.01f)
        assertEquals(63.5f, read("cabin", "612160")!!, 0.1f)
        val tires = "007\r0:61309A959F\r1:960000000000"
        val psi = listOf("fl", "fr", "rl", "rr").map { read("tire_$it", tires)!! }
        assertEquals(listOf(31.3f, 30.0f, 32.5f, 30.3f), psi.map { Math.round(it * 10) / 10f })
    }

    @Test
    fun `tires without a reading are blank, but a flat one is not`() {
        val tire = CustomPid.DEFAULTS.single { it.id == "tire_fl" }
        fun psi(byte: String) = tire.targetValue(tire.evaluate("6130" + byte + "8F958F00")!!)
        assertNull("asleep", psi("00"))
        assertNull("no sensor", psi("FF"))
        assertEquals(0f, psi("1D")!!, 0.01f)
        assertEquals("sensor reads a touch under zero", 0f, psi("1B")!!, 0f)
    }

    @Test
    fun `a saved sensor list gains new built-ins and keeps edits`() {
        val edited = pan.copy(formula = "A-40")
        val mine = pan.copy(id = "custom_1", name = "Mine", target = null)
        val oldTire = CustomPid(
            "tire_fl", "Tire FL (unverified)", "750", "2130", "A*0.0172-0.4829", FormulaUnit.BAR, Sensor.TIRE_FL,
            enabled = false, before = "ATCEA2A;ATTA2A", after = "ATCEA;ATAR"
        )
        val merged = CustomPid.withNewDefaults(listOf(edited, oldTire, mine))
        assertEquals(edited, merged.single { it.id == "trans_pan" })
        assertEquals(mine, merged.single { it.id == "custom_1" })
        assertEquals(CustomPid.DEFAULTS.single { it.id == "tire_fl" }, merged.single { it.id == "tire_fl" })
        assertEquals(CustomPid.DEFAULTS.map { it.id }.toSet() + "custom_1", merged.map { it.id }.toSet())
        assertEquals(merged.size, merged.map { it.id }.toSet().size)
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

package com.autoscope.obd

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/** Runs whole sessions through the same code a real adapter uses. */
@OptIn(ExperimentalCoroutinesApi::class)
class LivePathTest {
    private val saved = mutableListOf<TripSummary>()
    private var odometer = 0.0
    private val epoch = 1_790_000_000_000 // a realistic wall clock, so rounding mistakes show up

    @Before
    fun setUp() {
        ObdManager.customPids = { CustomPid.DEFAULTS }
        ObdManager.isMetric.value = false
        ObdManager.tripSink = object : TripSink {
            override fun save(trip: TripSummary): Long {
                val id = if (trip.id != 0L) trip.id else saved.size + 1L
                saved.removeAll { it.id == id }
                saved += trip.copy(id = id)
                return id
            }
            override fun addMiles(miles: Double) { odometer += miles }
        }
    }

    @After
    fun tearDown() {
        ObdManager.setTowMode(false)
        ObdManager.finishTrip()
        ObdManager.tripSink = null
    }

    private fun TestScope.truck(pan: ((Long) -> Float)? = null) =
        SimulatedTundra(clock = { testScheduler.currentTime }, random = Random(1), panOverride = pan)

    private fun TestScope.parkedTruck() =
        SimulatedTundra(clock = { testScheduler.currentTime }, random = Random(1), parked = true)

    /** Passes everything on while keeping a list of what was sent. */
    private class Recorder(private val link: ObdTransport) : ObdTransport {
        val sent = mutableListOf<String>()
        var engineMisses = 0
        override suspend fun command(cmd: String): String {
            sent += cmd
            return link.command(cmd).also { if (cmd.startsWith("010C") && it == "NO DATA") engineMisses++ }
        }
    }

    private fun TestScope.connect(link: ObdTransport, demo: Boolean = false): Job = launch {
        try {
            ObdManager.runSession(link, "test", demo, clock = { epoch + testScheduler.currentTime })
        } catch (_: IOException) {
        }
    }

    @Test
    fun `a real connection fills gauges, gear, peaks and the trip`() = runTest {
        val job = connect(truck())
        advanceTimeBy(20_000)
        assertEquals(ConnectionState.CONNECTED, ObdManager.connectionState.value)
        for (s in listOf(Sensor.RPM, Sensor.SPEED, Sensor.COOLANT, Sensor.TRANS_PAN, Sensor.TRANS_CONVERTER, Sensor.BATTERY, Sensor.AMBIENT)) {
            assertFalse("$s has no reading", ObdManager[s].isNaN())
        }
        assertTrue(ObdManager.peak(Sensor.SPEED) > 40f)
        assertTrue(ObdManager.currentGear.value, ObdManager.currentGear.value != "--")
        assertTrue(ObdManager.currentTrip.value!!.miles > 0.1)
        job.cancelAndJoin()
    }

    @Test
    fun `the 0-60 timer works on a real connection`() = runTest {
        val job = connect(truck())
        advanceTimeBy(45_000) // first run may start before polling does, so allow a second one
        assertTrue("${ObdManager.bestLaunch.value}", ObdManager.bestLaunch.value!! in 6.3f..7.5f) // 8.8 mph per second
        job.cancelAndJoin()
    }

    @Test
    fun `a hot transmission on a real connection raises the alert`() = runTest {
        val job = connect(truck(pan = { 226f }))
        advanceTimeBy(15_000)
        assertEquals("pan_critical", ObdManager.alert.value?.id)
        job.cancelAndJoin()
        assertNull("alert must clear on disconnect", ObdManager.alert.value)
    }

    @Test
    fun `tow mode warns early and saves a tow summary`() = runTest {
        ObdManager.setTowMode(true)
        val job = connect(truck(pan = { ms -> 192f + ms / 60_000f * 6f }))
        advanceTimeBy(100_000)
        assertEquals("pan_rising", ObdManager.alert.value?.id)
        ObdManager.setTowMode(false)
        val tow = saved.single { it.isTowLog }
        assertTrue(tow.miles > 0.5)
        assertTrue(tow.peakPan > 200f)
        job.cancelAndJoin()
        ObdManager.finishTrip()
        assertTrue(saved.single { !it.isTowLog }.towed)
    }

    @Test
    fun `readings go blank on disconnect instead of freezing`() = runTest {
        val job = connect(truck())
        advanceTimeBy(10_000)
        job.cancelAndJoin()
        for (s in Sensor.values()) assertTrue("$s", ObdManager[s].isNaN())
        assertNull(ObdManager.available.value)
        assertEquals(ConnectionState.DISCONNECTED, ObdManager.connectionState.value)
    }

    @Test
    fun `demo mode never touches the odometer or trip history`() = runTest {
        val job = connect(truck(), demo = true)
        advanceTimeBy(120_000)
        assertTrue(ObdManager.currentTrip.value!!.miles > 1)
        job.cancelAndJoin()
        ObdManager.finishTrip()
        assertEquals(0.0, odometer, 0.0)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `demo peaks, launch times and tows don't carry over to the truck`() = runTest {
        ObdManager.setTowMode(true)
        val demo = connect(truck(pan = { 226f }), demo = true)
        advanceTimeBy(45_000)
        assertTrue(ObdManager.peak(Sensor.TRANS_PAN) > 220f)
        assertNotNull(ObdManager.bestLaunch.value)
        ObdManager.setTowMode(false)
        assertNotNull(ObdManager.currentTow.value)
        demo.cancelAndJoin()

        val real = connect(truck(pan = { 190f }))
        advanceTimeBy(5_000)
        assertTrue("${ObdManager.peak(Sensor.TRANS_PAN)}", ObdManager.peak(Sensor.TRANS_PAN) < 195f)
        assertNull(ObdManager.bestLaunch.value)
        assertNull(ObdManager.currentTow.value)
        assertTrue(saved.isEmpty())
        real.cancelAndJoin()
    }

    @Test
    fun `real miles reach the odometer whatever units are shown`() = runTest {
        ObdManager.isMetric.value = true
        val job = connect(truck())
        advanceTimeBy(120_000)
        job.cancelAndJoin()
        ObdManager.finishTrip()
        val trip = saved.single()
        assertEquals(trip.miles, odometer, 0.001)
        assertTrue("${trip.miles} miles", trip.miles in 1.0..1.6) // two minutes averaging 36 mph
    }

    @Test
    fun `a sensor that stops answering goes blank, then recovers`() = runTest {
        val truck = truck()
        var transDead = false
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String) = if (transDead && cmd == "2182") "NO DATA" else truck.command(cmd)
        })
        advanceTimeBy(10_000)
        assertFalse(ObdManager[Sensor.TRANS_PAN].isNaN())
        transDead = true
        advanceTimeBy(15_000)
        assertTrue(ObdManager[Sensor.TRANS_PAN].isNaN())
        assertFalse(ObdManager[Sensor.RPM].isNaN())
        transDead = false
        advanceTimeBy(10_000)
        assertFalse("must recover", ObdManager[Sensor.TRANS_PAN].isNaN())
        job.cancelAndJoin()
    }

    @Test
    fun `adapters that can't combine requests still work`() = runTest {
        val truck = truck()
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String) = if (cmd.startsWith("01") && cmd.length > 4) "?" else truck.command(cmd)
        })
        advanceTimeBy(20_000)
        assertFalse(ObdManager[Sensor.RPM].isNaN())
        assertFalse(ObdManager[Sensor.COOLANT].isNaN())
        job.cancelAndJoin()
    }

    @Test
    fun `sensors the truck lacks are not requested or shown`() = runTest {
        val truck = truck()
        val asked = mutableSetOf<String>()
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String): String { asked += cmd; return truck.command(cmd) }
        })
        advanceTimeBy(20_000)
        val available = ObdManager.available.value!!
        assertFalse(Sensor.FUEL_PRESSURE in available) // the simulator has no PID 0A
        assertFalse(Sensor.O2_B1 in available)         // nor 14, like a real 2021
        assertTrue(Sensor.TRANS_PAN in available)
        assertFalse(asked.any { it.startsWith("01") && it.drop(2).chunked(2).contains("0A") })
        job.cancelAndJoin()
    }

    @Test
    fun `every sensor a 2021 Tundra has gets a reading`() = runTest {
        val job = connect(truck())
        val page = launch { ObdManager.watch(Sensor.values().toSet()) }
        advanceTimeBy(30_000)
        val missingOn2021 = setOf(Sensor.MANIFOLD, Sensor.FUEL_PRESSURE, Sensor.O2_B1, Sensor.O2_B2)
        assertEquals(Sensor.values().toSet() - missingOn2021, ObdManager.available.value)
        for (s in Sensor.values().toSet() - missingOn2021) assertFalse("$s has no reading", ObdManager[s].isNaN())
        assertEquals(205f, ObdManager[Sensor.OIL], 2f)
        assertEquals(72f, ObdManager[Sensor.CABIN], 1f)
        assertEquals(33f, ObdManager[Sensor.TIRE_FL], 0.5f)
        assertEquals(32.5f, ObdManager[Sensor.TIRE_RR], 0.5f) // arrives in the second frame
        assertEquals(60_000f, ObdManager[Sensor.ODOMETER], 1f)
        assertTrue("${ObdManager.peak(Sensor.TORQUE)}", ObdManager.peak(Sensor.TORQUE) in 180f..220f) // 49% of 544 Nm
        assertFalse(ObdManager.currentGear.value, ObdManager.currentGear.value.startsWith("~"))
        page.cancelAndJoin()
        job.cancelAndJoin()
    }

    @Test
    fun `other modules are only read while a page shows them`() = runTest {
        val link = Recorder(truck())
        val job = connect(link)
        advanceTimeBy(30_000)
        val extra = ModuleRequest.ALL.map { it.request }.toSet()
        assertEquals("nothing is open", emptyList<String>(), link.sent.filter { it in extra })

        val page = launch { ObdManager.watch(setOf(Sensor.WHEEL_FL, Sensor.STEERING)) }
        advanceTimeBy(10_000)
        assertEquals("only what the page shows", setOf("2103", "2147"), link.sent.filter { it in extra }.toSet())
        assertEquals(-3f, ObdManager[Sensor.STEERING], 0.2f)
        page.cancelAndJoin()
        advanceTimeBy(1_000)
        link.sent.clear()
        advanceTimeBy(30_000)
        assertEquals("closed again", emptyList<String>(), link.sent.filter { it in extra })
        assertTrue("an old wheel speed must not linger", ObdManager[Sensor.WHEEL_FL].isNaN())
        assertEquals(0, link.engineMisses)
        job.cancelAndJoin()
    }

    @Test
    fun `readings a module refuses are dropped and the rest carry on`() = runTest {
        val truck = truck()
        val asked = mutableListOf<String>()
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String): String {
                asked += cmd
                return if (cmd == "2147" || cmd == "2116") "7F2112" else truck.command(cmd)
            }
        })
        val page = launch { ObdManager.watch(Sensor.values().toSet()) }
        advanceTimeBy(60_000)
        assertEquals(5, asked.count { it == "2147" })
        assertFalse(Sensor.SIDE_G in ObdManager.available.value!!)
        assertFalse(Sensor.TIRE_TEMP_FL in ObdManager.available.value!!)
        for (s in listOf(Sensor.WHEEL_FL, Sensor.TIRE_FL, Sensor.RPM)) assertFalse("$s must still work", ObdManager[s].isNaN())
        page.cancelAndJoin()
        job.cancelAndJoin()
    }

    @Test
    fun `an adapter that refuses the tire setup never sends the tire request`() = runTest {
        val truck = truck()
        val asked = mutableListOf<String>()
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String): String {
                asked += cmd
                return if (cmd.startsWith("ATCEA")) "?" else truck.command(cmd)
            }
        })
        advanceTimeBy(60_000)
        assertFalse("2130" in asked)
        assertFalse("given up on, so not offered", Sensor.TIRE_FL in ObdManager.available.value!!)
        assertEquals(5, asked.count { it == "ATCEA2A" })
        for (s in listOf(Sensor.RPM, Sensor.OIL, Sensor.CABIN)) assertFalse("$s must still work", ObdManager[s].isNaN())
        job.cancelAndJoin()
    }

    @Test
    fun `tires that wake up after minutes of parking still appear`() = runTest {
        val truck = truck()
        var asleep = true
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String): String {
                val reply = truck.command(cmd)
                return if (asleep && cmd == "2130") "007\r0:6130000000\r1:000000000000" else reply
            }
        })
        advanceTimeBy(180_000)
        assertTrue(ObdManager[Sensor.TIRE_FL].isNaN())
        asleep = false
        advanceTimeBy(15_000)
        assertEquals(33f, ObdManager[Sensor.TIRE_FL], 0.5f)
        job.cancelAndJoin()
    }

    @Test
    fun `a slow adapter still refreshes the sensors behind the warnings`() = slowAdapter(emptySet())

    @Test
    fun `and does so with every reading on screen`() = slowAdapter(Sensor.values().toSet())

    private fun slowAdapter(shown: Set<Sensor>) = runTest {
        val page = launch { ObdManager.watch(shown) }
        // 350 ms a command is a poor Bluetooth adapter.
        val slow = SimulatedTundra(clock = { testScheduler.currentTime }, latencyMs = 350, random = Random(1))
        val at = mutableMapOf<String, MutableList<Long>>()
        val job = connect(object : ObdTransport {
            override suspend fun command(cmd: String): String {
                at.getOrPut(cmd) { mutableListOf() } += testScheduler.currentTime
                return slow.command(cmd)
            }
        })
        advanceTimeBy(120_000)
        // The simulated truck keeps pulling away from stops, so this includes the 0-60 timer running.
        val gaps = at.getValue("2182").zipWithNext { a, b -> b - a }
        assertTrue("longest gap ${gaps.maxOrNull()} ms", gaps.maxOrNull()!! < Sensor.TRANS_PAN.staleMs)
        for (s in listOf(Sensor.TRANS_PAN, Sensor.COOLANT, Sensor.GEAR, Sensor.TIRE_FL, Sensor.ODOMETER)) {
            assertFalse("$s must not blank out between reads", ObdManager[s].isNaN())
        }
        page.cancelAndJoin()
        job.cancelAndJoin()
    }

    @Test
    fun `scanning all systems reads each one and then the gauges carry on`() = runTest {
        val link = Recorder(parkedTruck())
        val job = connect(link)
        advanceTimeBy(5_000)
        link.sent.clear()
        val steps = mutableListOf<String>()
        val scan = ObdManager.scanModules { steps += it }
        val sent = link.sent.toList()

        val codes = scan.results.associate { it.module.name to it.codes }
        assertEquals(listOf("C1201"), codes["ABS and stability control"])
        assertEquals("needs the second frame", listOf("C2121", "C2122", "C2123"), codes["Tire pressure"])
        for (clear in listOf("Airbags", "Instrument cluster", "Climate control")) assertEquals(clear, emptyList<String>(), codes[clear])
        assertEquals("found by searching", emptyList<String>(), codes["Steering angle sensor"])
        assertTrue("answers but can't be read", "Radio and display" in codes && codes["Radio and display"] == null)
        assertFalse("absent, and not expected on this truck", "Front radar" in codes)
        assertNull(scan.stopped)
        assertTrue(steps.last().contains("Looking for other systems"))
        assertTrue(scan.log().contains("7B0  ABS and stability control") && scan.log().contains("1380 > 53015201"))

        // Nothing that writes, clears or controls may ever go out.
        val requests = sent.filter { !it.startsWith("AT") }.toSet()
        assertEquals(emptySet<String>(), requests - ModuleResult.REQUESTS.toSet() - "010D" - pollRequests(requests))

        advanceTimeBy(15_000)
        for (s in listOf(Sensor.RPM, Sensor.COOLANT, Sensor.TRANS_PAN, Sensor.OIL)) assertFalse("$s", ObdManager[s].isNaN())
        job.cancelAndJoin()
    }

    @Test
    fun `a module that asks for more time is asked again`() = runTest {
        val truck = parkedTruck()
        var waits = 2
        val slow = object : ObdTransport {
            override suspend fun command(cmd: String): String {
                val reply = truck.command(cmd)
                return if (reply == "53015201" && waits-- > 0) "7F1378" else reply
            }
        }
        val job = connect(slow)
        advanceTimeBy(5_000)
        val scan = ObdManager.scanModules {}
        assertEquals(listOf("C1201"), scan.results.first { it.module.header == "7B0" }.codes)
        job.cancelAndJoin()
    }

    /** Ordinary gauge requests: they read live data only. */
    private fun pollRequests(requests: Set<String>) = requests.filter { it.take(2) in listOf("01", "21") }.toSet()

    @Test
    fun `a full scan is refused on the move and stops if the truck sets off`() = runTest {
        val driving = connect(truck())
        advanceTimeBy(5_000)
        val error = try { ObdManager.scanModules {}; null } catch (e: IOException) { e }
        assertTrue("${error?.message}", error!!.message!!.contains("Park first"))
        driving.cancelAndJoin()

        val truck = parkedTruck()
        val job = connect(truck)
        advanceTimeBy(5_000)
        val scan = ObdManager.scanModules { if ("cluster" in it) truck.parked = false }
        assertEquals("the truck started moving", scan.stopped)
        assertEquals("Scan stopped early", scan.sections().first().title)
        assertTrue(scan.results.none { it.module.name == "Steering angle sensor" })
        advanceTimeBy(15_000)
        assertFalse(ObdManager[Sensor.TRANS_PAN].isNaN())
        job.cancelAndJoin()
    }

    @Test
    fun `leaving the page mid-scan never strands the adapter on another module`() = runTest {
        // Stop at every point of the exchange, not just a convenient one.
        for (ms in 20L..620L step 40) {
            val link = Recorder(parkedTruck())
            val job = connect(link)
            advanceTimeBy(3_000)
            val scan = launch { ObdManager.scanModules {} }
            advanceTimeBy(ms)
            scan.cancelAndJoin()
            val codes = launch { ObdManager.readDiagnostics() }
            advanceTimeBy(ms / 4)
            codes.cancelAndJoin()
            advanceTimeBy(5_000)
            assertEquals("RPM requests that reached the wrong module after $ms ms", 0, link.engineMisses)
            assertFalse(ObdManager[Sensor.RPM].isNaN())
            job.cancelAndJoin()
        }
    }

    @Test
    fun `ignition off is reported, not treated as connected`() = runTest {
        try {
            ObdManager.runSession(object : ObdTransport {
                override suspend fun command(cmd: String) = if (cmd.startsWith("AT")) "OK" else "UNABLE TO CONNECT"
            }, "test", demo = false)
            fail("should not connect")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("ignition"))
        }
    }

    @Test
    fun `codes come from both modules and clearing really clears`() = runTest {
        val job = connect(truck(), demo = true)
        advanceTimeBy(3_000)
        val report = ObdManager.readDiagnostics()
        assertEquals(
            setOf(TroubleCode("P0420", CodeStatus.STORED), TroubleCode("P0711", CodeStatus.PENDING)), report.codes.toSet()
        )
        assertTrue(report.readiness!!.checkEngineLight)
        assertEquals("P0420", report.freezeFrame!!.code)
        assertNotNull(report.freezeFrame!!.values[Sensor.COOLANT])
        assertTrue(ObdManager.clearCodes())
        assertTrue(ObdManager.readDiagnostics().codes.isEmpty())
        job.cancelAndJoin()
    }

    @Test
    fun `codes are never invented or cleared without a vehicle`() = runTest {
        for (action in listOf<suspend () -> Any>({ ObdManager.readDiagnostics() }, { ObdManager.clearCodes() })) {
            val error = try { action(); null } catch (e: IOException) { e }
            assertNotNull("must need a connection", error)
        }
    }

    @Test
    fun `clearing is refused while a real engine is running`() = runTest {
        val job = connect(truck())
        advanceTimeBy(3_000)
        val error = try { ObdManager.clearCodes(); null } catch (e: IOException) { e }
        assertTrue("${error?.message}", error!!.message!!.contains("engine off"))
        job.cancelAndJoin()
    }
}

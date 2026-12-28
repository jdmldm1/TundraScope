package com.autoscope.obd

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.viewpager2.widget.ViewPager2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-port")
class MainScreenTest {
    private lateinit var controller: ActivityController<MainActivity>

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Does what Android does on rotation: save, destroy, then recreate from the saved state. */
    private fun rotate(orientation: String) {
        val state = Bundle()
        controller.pause().stop().saveInstanceState(state).destroy()
        RuntimeEnvironment.setQualifiers("+$orientation")
        controller = Robolectric.buildActivity(MainActivity::class.java).setup(state)
        idle()
    }

    @After
    fun tearDown() {
        controller.pause().stop().destroy()
    }

    @Test
    fun `rotating the phone there and back keeps the app running`() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        assertEquals("--", controller.get().findViewById<TextView>(R.id.tvTransPan).text)
        rotate("land")
        assertNotNull("landscape shows the pager", controller.get().findViewById<ViewPager2>(R.id.viewPagerGauges))
        rotate("port")
        assertNull(controller.get().findViewById<ViewPager2>(R.id.viewPagerGauges))
        assertEquals("--", controller.get().findViewById<TextView>(R.id.tvTransPan).text)
    }

    @Test
    fun `every landscape page opens`() {
        RuntimeEnvironment.setQualifiers("+land")
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        val pager = controller.get().findViewById<ViewPager2>(R.id.viewPagerGauges)
        assertEquals(Page.values().size, pager.adapter!!.itemCount)
        // These backgrounds hold a PNG chunk that desktop Java can't read. Android can.
        val unreadableHere = setOf(R.layout.page_engine_front, R.layout.page_chassis_top, R.layout.page_truck_side)
        for (page in Page.values().filter { it.layout !in unreadableHere }) {
            pager.setCurrentItem(page.ordinal, false)
            idle()
            assertEquals(page.ordinal, pager.currentItem)
        }
    }

    @Test
    fun `each tire gauge sits at its own corner of the truck`() {
        RuntimeEnvironment.setQualifiers("+land")
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        val pager = controller.get().findViewById<ViewPager2>(R.id.viewPagerGauges)
        pager.setCurrentItem(Page.TIRES.ordinal, false)
        idle()
        fun gauge(id: Int) = pager.findViewById<View>(id)
        val (fl, fr) = gauge(R.id.gaugeFL) to gauge(R.id.gaugeFR)
        val (rl, rr) = gauge(R.id.gaugeRL) to gauge(R.id.gaugeRR)
        assertTrue("left and right", fl.x < fr.x && rl.x < rr.x)
        assertTrue("front above rear", fl.y < rl.y && fr.y < rr.y)
    }

    @Test
    fun `the all sensors page lists every sensor exactly once`() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup() // for tearDown
        val listed = PageBinder.SENSOR_GROUPS.flatMap { it.second }
        assertEquals(Sensor.values().toSet(), listed.toSet())
        assertEquals(Sensor.values().size, listed.size)
        assertEquals("labels must tell sensors apart", listed.size, listed.map { it.label }.toSet().size)
    }

    @Test
    fun `the all sensors page fills in on a drive`() {
        RuntimeEnvironment.setQualifiers("+land")
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        val pager = controller.get().findViewById<ViewPager2>(R.id.viewPagerGauges)
        pager.setCurrentItem(Page.SENSORS.ordinal, false)
        idle()
        fun shown(): String {
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            return pager.findViewById<TextView>(R.id.panelText).text.toString()
        }
        assertTrue(shown(), shown().startsWith("Connect to the truck"))

        val clock = AtomicLong(1_790_000_000_000) // every look at the clock moves the drive on by 10 ms
        val truck = SimulatedTundra(clock = { clock.addAndGet(10) }, latencyMs = 0)
        val drive = CoroutineScope(Dispatchers.Default).launch {
            ObdManager.runSession(truck, "test", demo = true, clock = clock::get, pauseMs = 1)
        }
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while ((": --" in shown() || "Tire RR" !in shown()) && System.nanoTime() < deadline) Thread.sleep(50)
            val text = shown()
            assertFalse(text, ": --" in text)
            for (line in listOf("DEMO DATA", "Engine oil: 20", "Converter clutch: ", "Tire RR: 32", "Odometer: 60,000 mi")) {
                assertTrue("$line missing from\n$text", line in text)
            }
        } finally {
            runBlocking { drive.cancelAndJoin() }
        }
    }

    @Test
    fun `the dimmer changes screen brightness`() {
        RuntimeEnvironment.setQualifiers("+land")
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        val activity = controller.get()
        val dimmer = activity.findViewById<SeekBar>(R.id.dimmerSeekBar)
        dimmer.progress = 40
        assertEquals(0.4f, activity.window.attributes.screenBrightness, 0.001f)
        dimmer.progress = 100
        assertEquals(-1f, activity.window.attributes.screenBrightness, 0f)
    }
}

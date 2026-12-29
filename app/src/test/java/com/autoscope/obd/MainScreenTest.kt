package com.autoscope.obd

import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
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
import org.robolectric.shadows.ShadowDialog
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

    /** Everything readable in a view, one piece of text a line, top to bottom. */
    private fun texts(view: View): String = when {
        view.visibility != View.VISIBLE -> ""
        view is TextView -> view.text.toString()
        view is ViewGroup -> (0 until view.childCount).map { texts(view.getChildAt(it)) }.filter { it.isNotEmpty() }.joinToString("\n")
        else -> ""
    }

    private fun panel(within: View) = texts(within.findViewById<View>(R.id.panelText).parent as View)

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
        for (page in Page.values()) {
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
        fun gauge(name: String): Rect {
            val found = ArrayList<View>()
            pager.findViewsWithText(found, name, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            return Rect().also { pager.offsetDescendantRectToMyCoords(found.single(), it) }
        }
        val (fl, fr) = gauge("Front left") to gauge("Front right")
        val (rl, rr) = gauge("Rear left") to gauge("Rear right")
        assertTrue("left and right", fl.left < fr.left && rl.left < rr.left)
        assertTrue("front above rear", fl.top < rl.top && fr.top < rr.top)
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
            return panel(pager)
        }
        assertTrue(shown(), shown().startsWith("Connect to the truck"))

        val clock = AtomicLong(1_790_000_000_000) // every look at the clock moves the drive on by 10 ms
        val truck = SimulatedTundra(clock = { clock.addAndGet(10) }, latencyMs = 0)
        val drive = CoroutineScope(Dispatchers.Default).launch {
            ObdManager.runSession(truck, "test", demo = true, clock = clock::get, pauseMs = 1)
        }
        try {
            // Counted, because looking moves Robolectric's clock on and a deadline would pass almost at once.
            var text = shown()
            for (attempt in 1..400) {
                if ("\n--" !in text && "Tire RR" in text) break
                Thread.sleep(50)
                text = shown()
            }
            assertFalse(text, "\n--" in text)
            for (line in listOf("Demo data", "Engine oil\n20", "Converter clutch\n", "Tire RR\n32", "Odometer\n60,000 mi")) {
                assertTrue("$line missing from\n$text", line in text)
            }
        } finally {
            runBlocking { drive.cancelAndJoin() }
        }
    }

    @Test
    fun `an engine scan says what it didn't check, and a full scan covers it`() {
        RuntimeEnvironment.setQualifiers("+land")
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        val pager = controller.get().findViewById<ViewPager2>(R.id.viewPagerGauges)
        val truck = SimulatedTundra(latencyMs = 0, parked = true)
        val drive = CoroutineScope(Dispatchers.Default).launch { ObdManager.runSession(truck, "test", demo = true, pauseMs = 1) }
        fun text() = panel(pager)
        fun tapAndWait(id: Int, expected: String): String {
            pager.findViewById<View>(id).performClick()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (expected !in text() && System.nanoTime() < deadline) { idle(); Thread.sleep(20) }
            assertTrue("$expected missing from\n${text()}", expected in text())
            return text()
        }
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (ObdManager[Sensor.SPEED].isNaN() && System.nanoTime() < deadline) Thread.sleep(20)
            pager.setCurrentItem(Page.CODES.ordinal, false)
            idle()
            tapAndWait(R.id.panelButton1, "ABS, airbags and other systems weren't checked")
            assertEquals(View.GONE, pager.findViewById<View>(R.id.panelButton4).visibility)
            val full = tapAndWait(R.id.panelButton3, "Airbags\nNo codes")
            assertTrue(full, full.startsWith("Demo data"))
            assertFalse("a full scan did check them", "weren't checked" in full)
            assertTrue(full, "C1201\nEngine Control System Fault" in full && "Not readable" in full)
            idle()
            assertEquals(View.VISIBLE, pager.findViewById<View>(R.id.panelButton4).visibility)
        } finally {
            runBlocking { drive.cancelAndJoin() }
        }
    }

    @Test
    fun `every page can be opened from the menu and closed again`() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        for (page in Page.values()) {
            controller.get().findViewById<View>(R.id.btnPages).performClick()
            idle()
            val menu = ShadowDialog.getLatestDialog()
            val tiles = ArrayList<View>()
            menu.window!!.decorView.findViewsWithText(tiles, page.title, View.FIND_VIEWS_WITH_TEXT)
            tiles.single { (it as TextView).text.toString() == page.title }.performClick()
            idle()
            assertFalse("the menu closes", menu.isShowing)
            val opened = ShadowDialog.getLatestDialog()
            val title = opened.findViewById<TextView>(R.id.tvPageTitle)
            assertEquals(page.title, title.text.toString())
            title.performClick()
            idle()
            assertFalse("${page.title} closes", opened.isShowing)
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

package com.autoscope.obd

import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.PaneTemplate
import androidx.car.app.testing.TestCarContext
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The car library rejects templates that break its rules, so building them is the test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CarScreenTest {
    private val carContext by lazy { TestCarContext.createCarContext(ApplicationProvider.getApplicationContext()) }

    @Test
    fun `dashboard builds a template the car host accepts`() {
        val screen = DashboardScreen(carContext)
        for (mode in CarMode.values()) {
            screen.mode = mode
            val template = screen.onGetTemplate() as GridTemplate
            assertEquals(6, template.singleList!!.items.size)
        }
    }

    @Test
    fun `menu, codes and garage screens are accepted too`() {
        assertTrue(CarMenuScreen(carContext, DashboardScreen(carContext)).onGetTemplate() is ListTemplate)
        assertTrue(CarCodesScreen(carContext).onGetTemplate() is ListTemplate)
        assertTrue(MaintenanceScreen(carContext).onGetTemplate() is PaneTemplate)
    }
}

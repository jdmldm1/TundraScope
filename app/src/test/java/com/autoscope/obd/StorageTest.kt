package com.autoscope.obd

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StorageTest {
    private val context by lazy { ApplicationProvider.getApplicationContext<Context>() }
    private fun trip(id: Long = 0, start: Long = 1_000) = TripSummary(
        id, start, start + 60_000, false, true, 12.5, 0.8, 214f, 220f, 199f, 42, 3.5f, 191f, 195f, Float.NaN, 10.4f
    )

    @Test
    fun `trips survive a round trip, including missing values`() {
        TripStore(context).use { store ->
            val id = store.save(trip())
            assertEquals(trip(id), store.recent().single())
            assertEquals(id, store.save(trip(id).copy(miles = 20.0)))
            assertEquals(20.0, store.recent().single().miles, 0.0)
            store.save(trip(start = 9_000))
            assertEquals(listOf(9_000L, 1_000L), store.recent().map { it.startMs })
        }
    }

    @Test
    fun `custom sensors survive being stored`() {
        assertEquals(CustomPid.DEFAULTS, AppSettings.pidsFromJson(AppSettings.pidsToJson(CustomPid.DEFAULTS)))
        assertNull(AppSettings.pidsFromJson("not json"))
    }

    @Test
    fun `odometer keeps its old value and counts slow driving`() {
        val prefs = context.getSharedPreferences("autoscope_maintenance", Context.MODE_PRIVATE)
        prefs.edit().clear().putFloat("total_mileage", 134_567f).commit()
        MaintenanceManager.init(context)
        assertEquals(134_567.0, MaintenanceManager.totalMileage.value, 0.0)
        repeat(2_000) { MaintenanceManager.addTripMileage(0.0025) }
        assertEquals(134_572.0, MaintenanceManager.totalMileage.value, 0.01)
        MaintenanceManager.init(context)
        assertEquals(134_572.0, MaintenanceManager.totalMileage.value, 0.01)
    }

    @Test
    fun `correcting the odometer keeps service countdowns`() {
        context.getSharedPreferences("autoscope_maintenance", Context.MODE_PRIVATE).edit().clear().commit()
        MaintenanceManager.init(context)
        MaintenanceManager.resetOilChange()
        MaintenanceManager.addTripMileage(1_000.0)
        assertEquals(4_000f, MaintenanceManager.milesUntilOilChange.value, 0.1f)
        MaintenanceManager.setOdometer(61_250.0)
        assertEquals(61_250.0, MaintenanceManager.totalMileage.value, 0.0)
        assertEquals(4_000f, MaintenanceManager.milesUntilOilChange.value, 0.1f)
        assertTrue(MaintenanceManager.dueSoon().none { "Oil" in it })
    }
}

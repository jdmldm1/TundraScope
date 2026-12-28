package com.autoscope.obd

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

object MaintenanceManager {
    private const val PREFS_NAME = "autoscope_maintenance"
    private const val KEY_TOTAL_MILEAGE_FLOAT = "total_mileage" // versions before 1.1
    private const val KEY_TOTAL_MILEAGE = "total_mileage_precise"
    private const val KEY_OIL_CHANGE_MILEAGE = "last_oil_change_mileage"
    private const val KEY_TIRE_ROTATION_MILEAGE = "last_tire_rotation_mileage"
    private const val KEY_TRANS_FLUID_MILEAGE = "last_trans_fluid_mileage"

    private lateinit var prefs: SharedPreferences

    // A Float can't add a few feet to 120,000 miles, so slow driving was silently lost.
    val totalMileage = MutableStateFlow(0.0)
    val milesUntilOilChange = MutableStateFlow(0f)
    val milesUntilTireRotation = MutableStateFlow(0f)
    val milesUntilTransFluid = MutableStateFlow(0f)

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        totalMileage.value = prefs.getString(KEY_TOTAL_MILEAGE, null)?.toDoubleOrNull()
            ?: prefs.getFloat(KEY_TOTAL_MILEAGE_FLOAT, 120000f).toDouble()
        updateCalculations()
    }

    @Synchronized
    fun addTripMileage(miles: Double) {
        if (miles <= 0) return
        store(totalMileage.value + miles)
    }

    /** Corrects the odometer to match the truck. Miles since each service stay the same. */
    @Synchronized
    fun setOdometer(miles: Double) {
        val shift = (miles - totalMileage.value).toFloat()
        val edit = prefs.edit()
        for ((key, last) in lastServices()) edit.putFloat(key, last + shift)
        edit.apply()
        store(miles)
    }

    private fun store(miles: Double) {
        totalMileage.value = miles
        prefs.edit().putString(KEY_TOTAL_MILEAGE, miles.toString()).apply()
        updateCalculations()
    }

    fun resetOilChange() = reset(KEY_OIL_CHANGE_MILEAGE)
    fun resetTireRotation() = reset(KEY_TIRE_ROTATION_MILEAGE)
    fun resetTransFluid() = reset(KEY_TRANS_FLUID_MILEAGE)

    private fun reset(key: String) {
        prefs.edit().putFloat(key, totalMileage.value.toFloat()).apply()
        updateCalculations()
    }

    /** Mileage at each last service. Unset ones are pinned on first use so they count down from there. */
    private fun lastServices(): Map<String, Float> {
        val current = totalMileage.value.toFloat()
        val defaults = mapOf(
            KEY_OIL_CHANGE_MILEAGE to 4500f,
            KEY_TIRE_ROTATION_MILEAGE to 8000f,
            KEY_TRANS_FLUID_MILEAGE to 55000f
        )
        val edit = prefs.edit()
        val result = defaults.mapValues { (key, sinceService) ->
            if (!prefs.contains(key)) edit.putFloat(key, current - sinceService)
            prefs.getFloat(key, current - sinceService)
        }
        edit.apply()
        return result
    }

    private fun updateCalculations() {
        val current = totalMileage.value.toFloat()
        val last = lastServices()
        milesUntilOilChange.value = 5000f - (current - last.getValue(KEY_OIL_CHANGE_MILEAGE))
        milesUntilTireRotation.value = 10000f - (current - last.getValue(KEY_TIRE_ROTATION_MILEAGE))
        milesUntilTransFluid.value = 60000f - (current - last.getValue(KEY_TRANS_FLUID_MILEAGE))
    }

    fun dueSoon(): List<String> = listOfNotNull(
        "Oil change due very soon.".takeIf { milesUntilOilChange.value < 500 },
        "Tire rotation recommended.".takeIf { milesUntilTireRotation.value < 1000 },
        "Plan for transmission fluid service.".takeIf { milesUntilTransFluid.value < 5000 }
    )
}

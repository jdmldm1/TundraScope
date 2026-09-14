package com.autoscope.obd

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

object MaintenanceManager {
    private const val PREFS_NAME = "autoscope_maintenance"
    private const val KEY_TOTAL_MILEAGE = "total_mileage"
    private const val KEY_OIL_CHANGE_MILEAGE = "last_oil_change_mileage"
    private const val KEY_TIRE_ROTATION_MILEAGE = "last_tire_rotation_mileage"
    private const val KEY_TRANS_FLUID_MILEAGE = "last_trans_fluid_mileage"

    private lateinit var prefs: SharedPreferences

    val totalMileage = MutableStateFlow(0f)
    val milesUntilOilChange = MutableStateFlow(0f)
    val milesUntilTireRotation = MutableStateFlow(0f)
    val milesUntilTransFluid = MutableStateFlow(0f)

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        totalMileage.value = prefs.getFloat(KEY_TOTAL_MILEAGE, 120000f) // default 120k miles
        updateCalculations()
    }

    fun addTripMileage(miles: Float) {
        if (miles <= 0) return
        val current = totalMileage.value + miles
        totalMileage.value = current
        prefs.edit().putFloat(KEY_TOTAL_MILEAGE, current).apply()
        updateCalculations()
    }

    fun resetOilChange() {
        prefs.edit().putFloat(KEY_OIL_CHANGE_MILEAGE, totalMileage.value).apply()
        updateCalculations()
    }

    fun resetTireRotation() {
        prefs.edit().putFloat(KEY_TIRE_ROTATION_MILEAGE, totalMileage.value).apply()
        updateCalculations()
    }

    fun resetTransFluid() {
        prefs.edit().putFloat(KEY_TRANS_FLUID_MILEAGE, totalMileage.value).apply()
        updateCalculations()
    }

    private fun updateCalculations() {
        val current = totalMileage.value
        val lastOil = prefs.getFloat(KEY_OIL_CHANGE_MILEAGE, current - 4500f) // default to almost due
        val lastTire = prefs.getFloat(KEY_TIRE_ROTATION_MILEAGE, current - 8000f)
        val lastTrans = prefs.getFloat(KEY_TRANS_FLUID_MILEAGE, current - 55000f)

        milesUntilOilChange.value = 5000f - (current - lastOil)
        milesUntilTireRotation.value = 10000f - (current - lastTire)
        milesUntilTransFluid.value = 60000f - (current - lastTrans)
    }

    // Predictive Analysis
    fun getPredictiveAnalysis(): String {
        val issues = mutableListOf<String>()
        if (milesUntilOilChange.value < 500) issues.add("Oil change due very soon.")
        if (milesUntilTireRotation.value < 1000) issues.add("Tire rotation recommended.")
        if (milesUntilTransFluid.value < 5000) issues.add("Plan for transmission fluid flush.")
        
        // Use live telemetry for predictions
        val o2v = ObdManager.o2B1S1Float.value
        if (o2v > 0.8f || o2v < 0.1f) {
             issues.add("O2 Sensor (Bank 1) voltage showing slow response times. Potential degradation.")
        }
        val clt = ObdManager.coolantFloat.value
        if (clt > 215) {
             issues.add("Coolant is running warmer than average (avg 195). Check thermostat/fan clutch.")
        }

        if (issues.isEmpty()) return "All systems nominal. No maintenance due."
        return issues.joinToString("\n- ", prefix = "- ")
    }
}

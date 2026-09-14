package com.autoscope.obd

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MaintenanceScreen(carContext: CarContext) : Screen(carContext) {
    
    private var totalMiles = 0f
    private var oilMiles = 0f
    private var tireMiles = 0f
    private var transMiles = 0f
    
    init {
        val scope = CoroutineScope(Dispatchers.Main)
        scope.launch { MaintenanceManager.totalMileage.collect { totalMiles = it; invalidate() } }
        scope.launch { MaintenanceManager.milesUntilOilChange.collect { oilMiles = it; invalidate() } }
        scope.launch { MaintenanceManager.milesUntilTireRotation.collect { tireMiles = it; invalidate() } }
        scope.launch { MaintenanceManager.milesUntilTransFluid.collect { transMiles = it; invalidate() } }
    }

    override fun onGetTemplate(): Template {
        val paneBuilder = Pane.Builder()
        
        paneBuilder.addRow(
            Row.Builder()
                .setTitle("Odometer")
                .addText(String.format("%,.0f miles", totalMiles))
                .build()
        )
        
        paneBuilder.addRow(
            Row.Builder()
                .setTitle("Engine Oil Change")
                .addText(if (oilMiles < 0) "OVERDUE by %,.0f miles".format(-oilMiles) else "Due in %,.0f miles".format(oilMiles))
                .build()
        )
        
        paneBuilder.addRow(
            Row.Builder()
                .setTitle("Tire Rotation")
                .addText(if (tireMiles < 0) "OVERDUE by %,.0f miles".format(-tireMiles) else "Due in %,.0f miles".format(tireMiles))
                .build()
        )
        
        paneBuilder.addRow(
            Row.Builder()
                .setTitle("Transmission Fluid")
                .addText(if (transMiles < 0) "OVERDUE by %,.0f miles".format(-transMiles) else "Due in %,.0f miles".format(transMiles))
                .build()
        )

        return PaneTemplate.Builder(paneBuilder.build())
            .setTitle("Digital Garage")
            .setHeaderAction(Action.BACK)
            .build()
    }
}

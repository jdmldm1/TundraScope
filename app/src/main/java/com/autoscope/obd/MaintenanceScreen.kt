package com.autoscope.obd

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

class MaintenanceScreen(carContext: CarContext) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val pane = Pane.Builder()
            .addRow(row("Odometer", "%,.0f miles".format(MaintenanceManager.totalMileage.value)))
            .addRow(row("Engine Oil Change", due(MaintenanceManager.milesUntilOilChange.value)))
            .addRow(row("Tire Rotation", due(MaintenanceManager.milesUntilTireRotation.value)))
            .addRow(row("Transmission Fluid", due(MaintenanceManager.milesUntilTransFluid.value)))
            .build()
        return PaneTemplate.Builder(pane).setTitle("Digital Garage").setHeaderAction(Action.BACK).build()
    }

    private fun row(title: String, text: String) = Row.Builder().setTitle(title).addText(text).build()

    private fun due(miles: Float) =
        if (miles < 0) "OVERDUE by %,.0f miles".format(-miles) else "Due in %,.0f miles".format(miles)
}

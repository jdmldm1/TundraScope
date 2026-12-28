package com.autoscope.obd

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Starts recording when the phone connects to the truck or the OBD adapter. */
class AutoStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        if (!ObdConnectionService.hasBluetoothPermission(context)) return
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
        val name = try { device.name ?: "" } catch (_: SecurityException) { return }

        val isTruck = name.contains("Tundra", ignoreCase = true) || name.contains("Toyota", ignoreCase = true)
        val isAdapter = device.address == AppSettings.adapterAddress || BluetoothService.looksLikeAdapter(device)
        if (isTruck || isAdapter) ObdConnectionService.start(context)
        if (isTruck) launchApp(context)
    }

    /** Android only allows this from the background if "Appear on top" is granted. */
    private fun launchApp(context: Context) {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            context.startActivity(launchIntent)
        } catch (e: Exception) {
            Log.e("AutoStart", "Failed to auto-start app", e)
        }
    }
}

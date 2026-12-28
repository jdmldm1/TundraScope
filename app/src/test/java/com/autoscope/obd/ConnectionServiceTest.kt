package com.autoscope.obd

import android.app.NotificationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ConnectionServiceTest {
    @Test
    fun `a status arriving after the service stops leaves no notification behind`() {
        val manager = ApplicationProvider.getApplicationContext<TundraScopeApp>().getSystemService(NotificationManager::class.java)
        val idle = { shadowOf(Looper.getMainLooper()).idle() }
        val service = Robolectric.buildService(ObdConnectionService::class.java).create().startCommand(0, 1)
        idle()
        assertEquals(1, manager.activeNotifications.size)

        BluetoothService.stop()
        idle()
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        ObdManager.setStatus(ConnectionState.CONNECTING, "Connecting to demo...")
        idle()
        assertEquals(0, manager.activeNotifications.size)

        service.destroy()
        ObdManager.setStatus(ConnectionState.DISCONNECTED, "Ready to connect")
    }
}

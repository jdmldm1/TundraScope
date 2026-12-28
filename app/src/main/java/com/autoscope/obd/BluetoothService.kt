package com.autoscope.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

/** Finds the paired OBD adapter and keeps a session running on it. */
object BluetoothService {
    private const val TAG = "ObdBluetooth"
    private const val RETRY_MS = 5_000L
    private const val GIVE_UP_MS = 10 * 60_000L
    private val UUID_SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var socket: BluetoothSocket? = null

    val isRunning: Boolean get() = job?.isActive == true

    fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @SuppressLint("MissingPermission")
    fun looksLikeAdapter(device: BluetoothDevice): Boolean {
        val name = device.name?.uppercase() ?: return false
        return listOf("OBD", "VLINK", "ELM", "VEEPEAK").any { it in name }
    }

    /** Safe to call repeatedly. Gives up after ten minutes without a vehicle to save battery. */
    @Synchronized
    fun start(context: Context) {
        if (isRunning || ObdManager.isDemoActive) return
        launchLoop(context.applicationContext)
    }

    private fun launchLoop(app: Context) {
        job = scope.launch { connectLoop(app) }.also {
            it.invokeOnCompletion { cause ->
                if (cause == null) ObdManager.setStatus(ConnectionState.DISCONNECTED, "Stopped looking. Tap connect to retry.")
            }
        }
    }

    @Synchronized
    fun connectManually(context: Context, device: BluetoothDevice) {
        AppSettings.adapterAddress = device.address
        ObdManager.stopDemoMode()
        stop()
        launchLoop(context.applicationContext)
    }

    @Synchronized
    fun stop() {
        val running = job ?: return
        running.cancel()
        job = null
        ObdManager.setStatus(ConnectionState.DISCONNECTED, "Disconnected")
        // Unblocks a connect() or read() that cancellation alone can't interrupt.
        closeSocket()
    }

    private suspend fun connectLoop(context: Context) {
        var lastConnected = SystemClock.elapsedRealtime()
        while (scope.isActive && SystemClock.elapsedRealtime() - lastConnected < GIVE_UP_MS) {
            try {
                val device = findDevice(context)
                if (device == null) {
                    ObdManager.setStatus(ConnectionState.DISCONNECTED, "No paired OBD adapter found")
                } else {
                    runDevice(device) { lastConnected = SystemClock.elapsedRealtime() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Connection ended: ${e.message}")
                ObdManager.setStatus(ConnectionState.ERROR, e.message ?: "Bluetooth error")
            } finally {
                closeSocket()
            }
            delay(RETRY_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private fun findDevice(context: Context): BluetoothDevice? {
        val adapter = adapter(context)?.takeIf { it.isEnabled } ?: throw IOException("Bluetooth is off")
        val paired = adapter.bondedDevices
        return paired.firstOrNull { it.address == AppSettings.adapterAddress } ?: paired.firstOrNull(::looksLikeAdapter)
    }

    @SuppressLint("MissingPermission")
    private suspend fun runDevice(device: BluetoothDevice, onConnected: () -> Unit) {
        val name = device.name ?: "OBD adapter"
        ObdManager.setStatus(ConnectionState.CONNECTING, "Connecting to $name...")
        val s = device.createRfcommSocketToServiceRecord(UUID_SPP)
        socket = s
        s.connect()
        val link = BluetoothTransport(s, onReply = {
            if (ObdManager.connectionState.value == ConnectionState.CONNECTED) onConnected()
        })
        ObdManager.runSession(link, name, demo = false)
    }

    private fun closeSocket() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
    }
}

private class BluetoothTransport(socket: BluetoothSocket, private val onReply: () -> Unit) : ObdTransport {
    private val input = socket.inputStream
    private val output = socket.outputStream
    private val buffer = ByteArray(1024)
    private var timeouts = 0

    override suspend fun command(cmd: String): String {
        // Discard anything left over from a request that timed out, or it would answer this one.
        while (input.available() > 0) input.read(buffer)
        output.write("$cmd\r".toByteArray())
        output.flush()

        val reply = StringBuilder()
        // The first request can take several seconds while the adapter finds the protocol.
        val deadline = SystemClock.elapsedRealtime() + if (cmd == "0100") 10_000 else 2_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (input.available() > 0) {
                reply.append(String(buffer, 0, input.read(buffer), Charsets.US_ASCII))
                if (reply.contains('>')) {
                    timeouts = 0
                    onReply()
                    return reply.toString().replace(">", "").replace("\u0000", "").trim()
                }
            } else {
                delay(4)
            }
        }
        if (++timeouts >= 3) throw IOException("Adapter stopped responding")
        return ""
    }
}

package com.autoscope.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import kotlinx.coroutines.*
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

object BluetoothService {
    private const val TAG = "ObdBluetooth"
    private val UUID_SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    
    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    
    var isConnected = false
    val isConnectedFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    val connectionStatus = kotlinx.coroutines.flow.MutableStateFlow("Disconnected")
    private var connectionJob: Job? = null

    @SuppressLint("MissingPermission")
    fun startAutoConnect() {
        if (connectionJob?.isActive == true) return
        
        connectionJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                if (!isConnected) {
                    try {
                        val adapter = BluetoothAdapter.getDefaultAdapter()
                        if (adapter != null && adapter.isEnabled) {
                            val pairedDevices = adapter.bondedDevices
                            val obdDevice = pairedDevices.firstOrNull { 
                                val name = it.name?.uppercase() ?: ""
                                name.contains("OBD") || name.contains("VLINK") || name.contains("ELM")
                            }
                            
                            if (obdDevice != null) {
                                Log.d(TAG, "Found OBD2 Device: ${obdDevice.name}. Connecting...")
                                connectToDevice(obdDevice)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Connection error: ${e.message}")
                    }
                }
                delay(5000) // retry every 5s if disconnected
            }
        }
    }
    
    @SuppressLint("MissingPermission")
    fun connectManually(device: BluetoothDevice) {
        connectionJob?.cancel()
        connectionJob = CoroutineScope(Dispatchers.IO).launch { connectToDevice(device) }
    }

    private suspend fun connectToDevice(device: BluetoothDevice) {
        try {
            socket = device.createRfcommSocketToServiceRecord(UUID_SPP)
            socket?.connect()
            inputStream = socket?.inputStream
            outputStream = socket?.outputStream
            isConnected = true
            isConnectedFlow.value = true
            connectionStatus.value = "Connected to ${device.name}"
            Log.d(TAG, "Connected to ${device.name}!")
            
            // Initialize ELM327
            sendCommand("ATZ") // Reset
            delay(1000)
            sendCommand("ATE0") // Echo off
            sendCommand("ATL0") // Linefeeds off
            sendCommand("ATSP0") // Auto protocol
            
            // Start Polling Loop
            pollData()
            
        } catch (e: Exception) {
            Log.e(TAG, "Failed to connect: ${e.message}")
            disconnect()
        }
    }
    
    private suspend fun pollData() {
        while (isConnected && socket?.isConnected == true) {
            try {
                // RPM: 01 0C
                val rpmHex = sendCommand("010C")
                parseAndEmit(rpmHex, "010C")
                
                // Speed: 01 0D
                val speedHex = sendCommand("010D")
                parseAndEmit(speedHex, "010D")
                
                // Coolant: 01 05
                val coolantHex = sendCommand("0105")
                parseAndEmit(coolantHex, "0105")
                
                // IAT: 01 0F
                val iatHex = sendCommand("010F")
                parseAndEmit(iatHex, "010F")
                
                // Load: 01 04
                val loadHex = sendCommand("0104")
                parseAndEmit(loadHex, "0104")
                
                // MAF: 01 10
                val mafHex = sendCommand("0110")
                parseAndEmit(mafHex, "0110")
                
            } catch (e: Exception) {
                Log.e(TAG, "Polling error: ${e.message}")
                disconnect()
            }
            delay(100) // Small delay between loops
        }
    }
    
    private suspend fun sendCommand(cmd: String): String {
        return withContext(Dispatchers.IO) {
            try {
                outputStream?.write(("$cmd\\r").toByteArray())
                outputStream?.flush()
                
                val buffer = ByteArray(1024)
                var bytes: Int
                val sb = StringBuilder()
                
                var timeout = 0
                while (true) {
                    if (inputStream?.available() ?: 0 > 0) {
                        bytes = inputStream!!.read(buffer)
                        val chunk = String(buffer, 0, bytes)
                        sb.append(chunk)
                        if (sb.contains(">")) {
                            break
                        }
                    } else {
                        delay(10)
                        timeout += 10
                        if (timeout > 2000) break // 2s timeout
                    }
                }
                sb.toString().replace(">", "").replace("\\r", "").replace("\\n", "").replace(" ", "").trim()
            } catch (e: Exception) {
                disconnect()
                ""
            }
        }
    }
    
    private fun parseAndEmit(response: String, cmd: String) {
        if (response.isEmpty() || response.contains("NO DATA") || response.contains("ERROR")) return
        
        // Response format for 010C is usually 410CXXXX
        val expectedPrefix = "41" + cmd.substring(2)
        val idx = response.indexOf(expectedPrefix)
        if (idx == -1) return
        
        val hexData = response.substring(idx + 4)
        if (hexData.length < 2) return
        
        try {
            when (cmd) {
                "010C" -> {
                    // RPM: ((A*256)+B)/4
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        ObdManager.rpmFloat.value = ((a * 256) + b) / 4f
                    }
                }
                "010D" -> {
                    // Speed: A (km/h)
                    val a = hexData.substring(0, 2).toInt(16)
                    val kmh = a.toFloat()
                    ObdManager.speedFloat.value = if (!ObdManager.isMetric.value) kmh * 0.621371f else kmh
                }
                "0105" -> {
                    // Coolant: A - 40 (Celsius)
                    val a = hexData.substring(0, 2).toInt(16)
                    val c = a - 40f
                    ObdManager.coolantFloat.value = if (!ObdManager.isMetric.value) (c * 9/5f) + 32f else c
                    if (ObdManager.coolantFloat.value > ObdManager.peakCoolant.value) ObdManager.peakCoolant.value = ObdManager.coolantFloat.value
                }
                "010F" -> {
                    // IAT: A - 40
                    val a = hexData.substring(0, 2).toInt(16)
                    val c = a - 40f
                    ObdManager.iatFloat.value = if (!ObdManager.isMetric.value) (c * 9/5f) + 32f else c
                }
                "0104" -> {
                    // Load: A * 100 / 255
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.loadFloat.value = a * 100f / 255f
                }
                "0110" -> {
                    // MAF: ((A*256)+B)/100
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        ObdManager.mafFloat.value = ((a * 256) + b) / 100f
                    }
                }
            }
        } catch (e: Exception) {
            // parsing error, ignore
        }
    }
    
    fun disconnect() {
        isConnected = false
        isConnectedFlow.value = false
        connectionStatus.value = "Disconnected"
        try { inputStream?.close() } catch(e: Exception){}
        try { outputStream?.close() } catch(e: Exception){}
        try { socket?.close() } catch(e: Exception){}
    }
}

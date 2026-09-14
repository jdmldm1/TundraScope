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
        ObdManager.stopDemoMode()
        connectionJob?.cancel()
        connectionJob = CoroutineScope(Dispatchers.IO).launch { connectToDevice(device) }
    }

    private suspend fun connectToDevice(device: BluetoothDevice) {
        ObdManager.stopDemoMode()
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
        var loopCount = 0
        while (isConnected && socket?.isConnected == true) {
            try {
                // Fast poll (every loop)
                parseAndEmit(sendCommand("010C"), "010C") // RPM
                parseAndEmit(sendCommand("010D"), "010D") // Speed
                parseAndEmit(sendCommand("0105"), "0105") // Coolant
                parseAndEmit(sendCommand("0104"), "0104") // Load
                parseAndEmit(sendCommand("0111"), "0111") // Throttle

                // Toyota Custom Trans Temp & TPMS (7E0 Header)
                sendCommand("ATSH7E0")
                parseToyotaTrans(sendCommand("2182"))
                parseTpms(sendCommand("212A"))
                sendCommand("ATSH7DF") // Reset to standard

                // Slow poll (every 5 loops to save bandwidth)
                if (loopCount % 5 == 0) {
                    parseAndEmit(sendCommand("010F"), "010F") // IAT
                    parseAndEmit(sendCommand("0110"), "0110") // MAF
                    parseAndEmit(sendCommand("012F"), "012F") // Fuel Level
                    parseAndEmit(sendCommand("010B"), "010B") // MAP
                    parseAndEmit(sendCommand("0106"), "0106") // STFT
                    parseAndEmit(sendCommand("0107"), "0107") // LTFT
                    parseAndEmit(sendCommand("0133"), "0133") // Baro
                    parseAndEmit(sendCommand("013C"), "013C") // Cat Temp
                    parseAndEmit(sendCommand("0144"), "0144") // AFR
                    parseAndEmit(sendCommand("010E"), "010E") // Timing Advance
                    parseAndEmit(sendCommand("010A"), "010A") // Fuel Rail Press
                    parseAndEmit(sendCommand("015C"), "015C") // Oil Temp
                    parseAndEmit(sendCommand("0114"), "0114") // O2 B1S1
                    parseAndEmit(sendCommand("0118"), "0118") // O2 B2S1
                    parseAndEmit(sendCommand("011F"), "011F") // Run Time
                    parseVoltage(sendCommand("ATRV"))
                }
                
                loopCount++
            } catch (e: Exception) {
                Log.e(TAG, "Polling error: ${e.message}")
                disconnect()
            }
            delay(100) // Small delay between loops
        }
    }

    private fun parseVoltage(voltStr: String) {
        val num = voltStr.replace(Regex("[^0-9.]"), "")
        num.toFloatOrNull()?.let { v ->
            ObdManager.batteryFloat.value = v
        }
    }

    private fun parseToyotaTrans(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("6182")
        if (idx != -1 && clean.length >= idx + 12) {
            try {
                val a = clean.substring(idx + 4, idx + 6).toInt(16)
                val b = clean.substring(idx + 6, idx + 8).toInt(16)
                val panC = (((a * 256) + b) * 7f / 100f) - 40f
                val panF = (panC * 9f / 5f) + 32f
                ObdManager.transPanFloat.value = if (ObdManager.isMetric.value) panC else panF

                val c = clean.substring(idx + 8, idx + 10).toInt(16)
                val d = clean.substring(idx + 10, idx + 12).toInt(16)
                val tcC = (((c * 256) + d) * 7f / 100f) - 40f
                val tcF = (tcC * 9f / 5f) + 32f
                ObdManager.transTCFloat.value = if (ObdManager.isMetric.value) tcC else tcF
            } catch (_: Exception) {}
        }
    }

    private fun parseTpms(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("612A") 
        if (idx != -1 && clean.length >= idx + 12) {
            try {
                val lf = clean.substring(idx + 4, idx + 6).toInt(16)
                val rf = clean.substring(idx + 6, idx + 8).toInt(16)
                val lr = clean.substring(idx + 8, idx + 10).toInt(16)
                val rr = clean.substring(idx + 10, idx + 12).toInt(16)
                
                val mult = if (ObdManager.isMetric.value) 0.25f else 0.25f * 0.145038f
                ObdManager.tireLFFloat.value = lf * mult
                ObdManager.tireRFFloat.value = rf * mult
                ObdManager.tireLRFloat.value = lr * mult
                ObdManager.tireRRFloat.value = rr * mult
            } catch(e:Exception){}
        }
    }
    
    private suspend fun sendCommand(cmd: String): String {
        return withContext(Dispatchers.IO) {
            try {
                outputStream?.write(("$cmd\r").toByteArray())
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
                sb.toString().replace(">", "").replace("\r", "").replace("\n", "").replace(" ", "").trim()
            } catch (e: Exception) {
                disconnect()
                ""
            }
        }
    }
    
    private fun parseAndEmit(response: String, cmd: String) {
        if (response.isEmpty() || response.contains("NO DATA") || response.contains("ERROR")) return
        
        val expectedPrefix = "41" + cmd.substring(2)
        val idx = response.indexOf(expectedPrefix)
        if (idx == -1) return
        
        val hexData = response.substring(idx + 4)
        if (hexData.length < 2) return
        
        try {
            when (cmd) {
                "010C" -> {
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        ObdManager.rpmFloat.value = ((a * 256) + b) / 4f
                    }
                }
                "010D" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val kmh = a.toFloat()
                    ObdManager.speedFloat.value = if (!ObdManager.isMetric.value) kmh * 0.621371f else kmh
                }
                "0105" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val c = a - 40f
                    ObdManager.coolantFloat.value = if (!ObdManager.isMetric.value) (c * 9/5f) + 32f else c
                }
                "010F" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val c = a - 40f
                    ObdManager.iatFloat.value = if (!ObdManager.isMetric.value) (c * 9/5f) + 32f else c
                }
                "0104" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.loadFloat.value = a * 100f / 255f
                }
                "0111" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.throttleFloat.value = a * 100f / 255f
                }
                "0110" -> {
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        ObdManager.mafFloat.value = ((a * 256) + b) / 100f
                    }
                }
                "012F" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.fuelFloat.value = a * 100f / 255f
                }
                "010B" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val kpa = a.toFloat()
                    ObdManager.mapFloat.value = if (!ObdManager.isMetric.value) kpa * 0.145038f else kpa
                }
                "0106" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.stftFloat.value = (a - 128) * 100f / 128f
                }
                "0107" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.ltftFloat.value = (a - 128) * 100f / 128f
                }
                "0133" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val kpa = a.toFloat()
                    ObdManager.baroFloat.value = if (!ObdManager.isMetric.value) kpa * 0.145038f else kpa
                }
                "013C" -> {
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        val c = ((a * 256) + b) / 10f - 40f
                        ObdManager.catFloat.value = if (!ObdManager.isMetric.value) (c * 9/5f) + 32f else c
                    }
                }
                "0144" -> {
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        val ratio = ((a * 256) + b) / 32768f
                        ObdManager.afrFloat.value = ratio * 14.7f
                    }
                }
                "010E" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.timingFloat.value = a / 2f - 64f
                }
                "010A" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val kpa = a * 3f
                    ObdManager.fuelPressFloat.value = if (!ObdManager.isMetric.value) kpa * 0.145038f else kpa
                }
                "015C" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    val c = a - 40f
                    ObdManager.oilFloat.value = if (!ObdManager.isMetric.value) (c * 9/5f) + 32f else c
                }
                "0114" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.o2B1S1Float.value = a / 200f
                }
                "0118" -> {
                    val a = hexData.substring(0, 2).toInt(16)
                    ObdManager.o2B2S1Float.value = a / 200f
                }
                "011F" -> {
                    if (hexData.length >= 4) {
                        val a = hexData.substring(0, 2).toInt(16)
                        val b = hexData.substring(2, 4).toInt(16)
                        ObdManager.runTimeFloat.value = ((a * 256) + b) / 60f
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

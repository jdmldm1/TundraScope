package com.autoscope.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

object ObdManager {

    val accentColorHex = MutableStateFlow("#00E5FF")
    val isMetric = MutableStateFlow(false)
    val isLogging = MutableStateFlow(false)
    val currentLogFile = MutableStateFlow("")


    val isNightMode = MutableStateFlow(false)
    val tripDistanceMiles = MutableStateFlow(0f)
    val fuelUsedGallons = MutableStateFlow(0f)
    val liveMpg = MutableStateFlow(0f)
    val avgMpg = MutableStateFlow(0f)

    init {
        CoroutineScope(Dispatchers.Default).launch {
            var lastTime = System.currentTimeMillis()
            while(true) {
                delay(1000)
                val now = System.currentTimeMillis()
                val dtHours = (now - lastTime) / 3600000f
                lastTime = now
                
                val spd = speedFloat.value
                val maf = mafFloat.value
                
                if (spd > 0 && maf > 0) {
                    val currentMpg = 11.43f * spd / maf
                    liveMpg.value = currentMpg
                    val dist = spd * dtHours
                    tripDistanceMiles.value += dist
                    val fuel = dist / currentMpg
                    fuelUsedGallons.value += fuel
                    
                    try {
                        MaintenanceManager.addTripMileage(dist)
                    } catch (e: Exception) {}
                } else {
                    liveMpg.value = 0f
                }
                
                if (fuelUsedGallons.value > 0.0001f) {
                    avgMpg.value = tripDistanceMiles.value / fuelUsedGallons.value
                }
            }
        }
    }

    val sweepProgress = kotlinx.coroutines.flow.MutableStateFlow<Float?>(null)
    private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    
    private var socket: BluetoothSocket? = null
    private var inStream: InputStream? = null
    private var outStream: OutputStream? = null

    // Connection Lifecycle
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _statusMessage = MutableStateFlow("Ready to Connect")
    val statusMessage: StateFlow<String> = _statusMessage

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName

    // Real-time Vehicle Parameters (Display Strings)
    private val _speed = MutableStateFlow("0 MPH")
    val speed: StateFlow<String> = _speed

    private val _engineRpm = MutableStateFlow("0 RPM")
    val engineRpm: StateFlow<String> = _engineRpm

    private val _transPanTemp = MutableStateFlow("185°F")
    val transPanTemp: StateFlow<String> = _transPanTemp

    private val _transConverterTemp = MutableStateFlow("192°F")
    val transConverterTemp: StateFlow<String> = _transConverterTemp

    private val _coolantTemp = MutableStateFlow("194°F")
    val coolantTemp: StateFlow<String> = _coolantTemp

    private val _engineLoad = MutableStateFlow("0%")
    val engineLoad: StateFlow<String> = _engineLoad

    private val _batteryVoltage = MutableStateFlow("14.1 V")
    val batteryVoltage: StateFlow<String> = _batteryVoltage

    private val _fuelLevel = MutableStateFlow("75%")
    val fuelLevel: StateFlow<String> = _fuelLevel

    private val _currentGear = MutableStateFlow("Park")
    val currentGear: StateFlow<String> = _currentGear

    // Numerical Floats for Gauge Arc Rendering
    val speedFloat = MutableStateFlow(0f)
    val rpmFloat = MutableStateFlow(650f)
    val transPanFloat = MutableStateFlow(185f)
    val transTCFloat = MutableStateFlow(192f)
    val coolantFloat = MutableStateFlow(194f)
    val loadFloat = MutableStateFlow(25f)
    val batteryFloat = MutableStateFlow(14.1f)
    val fuelFloat = MutableStateFlow(75f)

    val iatFloat = MutableStateFlow(90f)
    val mafFloat = MutableStateFlow(5f)
    val throttleFloat = MutableStateFlow(0f)
    val timingFloat = MutableStateFlow(10f)
    val mapFloat = MutableStateFlow(0f)
    val stftFloat = MutableStateFlow(0f)
    val ltftFloat = MutableStateFlow(0f)
    val ambientFloat = MutableStateFlow(85f)
    val fuelPressFloat = MutableStateFlow(40f)
    val baroFloat = MutableStateFlow(14.7f)
    val oilFloat = MutableStateFlow(190f)
    val catFloat = MutableStateFlow(800f)
    val peakOil = MutableStateFlow(190f)
    val peakCat = MutableStateFlow(800f)
    val afrFloat = MutableStateFlow(14.7f)
    val o2B1S1Float = MutableStateFlow(0.45f)
    val o2B2S1Float = MutableStateFlow(0.45f)
    val runTimeFloat = MutableStateFlow(0f)
    val tireLFFloat = MutableStateFlow(35f)
    val tireRFFloat = MutableStateFlow(35f)
    val tireLRFloat = MutableStateFlow(35f)
    val tireRRFloat = MutableStateFlow(35f)


    // Peak-Hold Session Stats
    val peakSpeed = MutableStateFlow(0f)
    val peakRpm = MutableStateFlow(0f)
    val peakTransPan = MutableStateFlow(185f)
    val peakTransTC = MutableStateFlow(192f)
    val peakCoolant = MutableStateFlow(194f)

    // Overheat Warning System
    private val _warningActive = MutableStateFlow(false)
    val warningActive: StateFlow<Boolean> = _warningActive

    private val _warningText = MutableStateFlow("")
    val warningText: StateFlow<String> = _warningText

    // 0-60 MPH Performance Timer
    private val _zeroToSixtyState = MutableStateFlow("ARMED")
    val zeroToSixtyState: StateFlow<String> = _zeroToSixtyState

    private val _zeroToSixtyTimer = MutableStateFlow(0.0f)
    val zeroToSixtyTimer: StateFlow<Float> = _zeroToSixtyTimer

    private val _bestZeroToSixty = MutableStateFlow<Float?>(null)
    val bestZeroToSixty: StateFlow<Float?> = _bestZeroToSixty

    private var launchStartTime = 0L
    private var isTimingLaunch = false

    var isDemoRunning = false
    private var pollThread: Thread? = null

    // Common Toyota Diagnostic Trouble Codes dictionary
    val toyotaDtcDescriptions = mapOf(
        "P0171" to "System Too Lean (Bank 1)",
        "P0174" to "System Too Lean (Bank 2)",
        "P0300" to "Random/Multiple Cylinder Misfire Detected",
        "P0301" to "Cylinder 1 Misfire Detected",
        "P0305" to "Cylinder 5 Misfire Detected",
        "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1)",
        "P0430" to "Catalyst System Efficiency Below Threshold (Bank 2)",
        "P0705" to "Transmission Range Sensor Circuit Malfunction (PRNDL)",
        "P2714" to "Pressure Control Solenoid 'D' Performance / Stuck Off",
        "P0118" to "Engine Coolant Temperature Circuit High"
    )

    fun resetPeaks() {
        peakSpeed.value = speedFloat.value
        peakRpm.value = rpmFloat.value
        peakTransPan.value = transPanFloat.value
        peakTransTC.value = transTCFloat.value
        peakCoolant.value = coolantFloat.value
        peakOil.value = oilFloat.value
        peakCat.value = catFloat.value

        peakOil.value = oilFloat.value
        peakCat.value = catFloat.value

    }

    private fun checkWarnings() {
        val pan = transPanFloat.value
        val tc = transTCFloat.value
        val clt = coolantFloat.value

        when {
            pan > 220f -> {
                _warningActive.value = true
                _warningText.value = "CRITICAL: TRANS PAN OVERHEAT (${pan.toInt()}°F) - DOWNSHIFT / STOP"
            }
            tc > 235f -> {
                _warningActive.value = true
                _warningText.value = "WARNING: CONVERTER TEMP HIGH (${tc.toInt()}°F) - UNLOCK / EASE LOAD"
            }
            clt > 225f -> {
                _warningActive.value = true
                _warningText.value = "WARNING: ENGINE COOLANT HIGH (${clt.toInt()}°F)"
            }
            pan > 212f -> {
                _warningActive.value = true
                _warningText.value = "ADVISORY: Trans Pan Fluid Running Warm (${pan.toInt()}°F)"
            }
            else -> {
                _warningActive.value = false
                _warningText.value = ""
            }
        }
    }

    private fun updateLaunchTimer(currentMph: Float) {
        if (!isTimingLaunch) {
            if (currentMph <= 0.5f) {
                _zeroToSixtyState.value = "ARMED (LAUNCH READY)"
            } else if (_zeroToSixtyState.value.startsWith("ARMED") && currentMph > 1.5f) {
                isTimingLaunch = true
                launchStartTime = System.currentTimeMillis()
                _zeroToSixtyState.value = "LAUNCHING..."
            }
        } else {
            val elapsed = (System.currentTimeMillis() - launchStartTime) / 1000f
            _zeroToSixtyTimer.value = elapsed
            if (currentMph >= 60.0f) {
                isTimingLaunch = false
                _zeroToSixtyState.value = String.format("PASSED 60: %.2fs", elapsed)
                val curBest = _bestZeroToSixty.value
                if (curBest == null || elapsed < curBest) {
                    _bestZeroToSixty.value = elapsed
                }
            } else if (elapsed > 18.0f) {
                isTimingLaunch = false
                _zeroToSixtyState.value = "TIMEOUT"
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice, onConnected: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (isDemoRunning) {
            stopDemoMode()
        }
        disconnect()

        _connectionState.value = ConnectionState.CONNECTING
        _connectedDeviceName.value = device.name ?: "OBD-II Device"
        _statusMessage.value = "Connecting to ${device.name}..."

        Thread {
            try {
                socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket?.connect()
                inStream = socket?.inputStream
                outStream = socket?.outputStream

                initializeTundraProtocol()

                _connectionState.value = ConnectionState.CONNECTED
                _statusMessage.value = "Connected to ${device.name} (Tundra 5.7L Live)"
                onConnected()
                startPolling()
            } catch (e: Exception) {
                _connectionState.value = ConnectionState.ERROR
                _statusMessage.value = "Connection failed: ${e.localizedMessage}"
                onError(e.localizedMessage ?: "Bluetooth error")
                disconnect()
            }
        }.start()
    }

    fun disconnect() {
        pollThread?.interrupt()
        pollThread = null
        try {
            inStream?.close()
            outStream?.close()
            socket?.close()
        } catch (_: Exception) {}
        socket = null
        inStream = null
        outStream = null
        _connectionState.value = ConnectionState.DISCONNECTED
        _connectedDeviceName.value = null
    }

    private fun initializeTundraProtocol() {
        sendCommand("ATZ\r")
        Thread.sleep(600)
        sendCommand("ATE0\r")
        sendCommand("ATL0\r")
        sendCommand("ATS0\r")
        sendCommand("ATSP6\r")
        sendCommand("ATCAF1\r")
    }

    private fun startPolling() {
        pollThread = Thread {
            while (socket?.isConnected == true && !Thread.currentThread().isInterrupted) {
                try {
                    val rpmHex = sendCommand("010C\r")
                    parseRpm(rpmHex)

                    val speedHex = sendCommand("010D\r")
                    parseSpeed(speedHex)

                    val coolantHex = sendCommand("0105\r")
                    parseCoolant(coolantHex)

                    val loadHex = sendCommand("0104\r")
                    parseLoad(loadHex)

                    val fuelHex = sendCommand("012F\r")
                    parseFuel(fuelHex)

                    val voltStr = sendCommand("ATRV\r")
                    parseVoltage(voltStr)

                    // Toyota Custom Trans Temp (Dual pan and torque converter sensors)
                    sendCommand("ATSH7E0\r")
                    val transHex = sendCommand("2182\r")
                    parseToyotaTransmissionTemps(transHex)
                    sendCommand("ATSH7DF\r")

                    checkWarnings()
                    updateLaunchTimer(speedFloat.value)

                    Thread.sleep(150)
                } catch (e: Exception) {
                    if (Thread.currentThread().isInterrupted) break
                    Thread.sleep(800)
                }
            }
        }
        pollThread?.start()
    }

    @Synchronized
    fun sendCommand(cmd: String): String {
        outStream?.write(cmd.toByteArray())
        outStream?.flush()
        
        val buffer = ByteArray(1024)
        var bytes: Int
        var response = ""
        
        val startTime = System.currentTimeMillis()
        while (!response.contains(">") && (System.currentTimeMillis() - startTime) < 2500) {
            bytes = inStream?.read(buffer) ?: 0
            if (bytes > 0) {
                response += String(buffer, 0, bytes)
            }
        }
        return response.replace(">", "").trim()
    }

    private fun parseRpm(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("410C")
        if (idx != -1 && clean.length >= idx + 8) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val b = clean.substring(idx + 6, idx + 8).toInt(16)
            val r = ((a * 256) + b) / 4f
            rpmFloat.value = r
            if (r > peakRpm.value) peakRpm.value = r
            _engineRpm.value = String.format("%,d RPM", r.toInt())
        }
    }

    private fun parseSpeed(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("410D")
        if (idx != -1 && clean.length >= idx + 6) {
            val kmh = clean.substring(idx + 4, idx + 6).toInt(16)
            val mph = (kmh * 0.621371f)
            speedFloat.value = mph
            if (mph > peakSpeed.value) peakSpeed.value = mph
            _speed.value = "${mph.toInt()} MPH"

            // Estimate gear based on 6-speed AB60E/F ratios
            _currentGear.value = when {
                mph < 0.5f -> "Park/Stop"
                mph < 14f -> "1st"
                mph < 26f -> "2nd"
                mph < 38f -> "3rd"
                mph < 48f -> "4th"
                mph < 58f -> "5th"
                else -> "6th OD"
            }
        }
    }

    private fun parseCoolant(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4105")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val tempC = a - 40f
            val tempF = (tempC * 9f / 5f) + 32f
            coolantFloat.value = tempF
            if (tempF > peakCoolant.value) peakCoolant.value = tempF
            _coolantTemp.value = "${tempF.toInt()}°F"
        }
    }

    private fun parseLoad(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4104")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val pct = (a * 100f) / 255f
            loadFloat.value = pct
            _engineLoad.value = "${pct.toInt()}%"
        }
    }

    private fun parseFuel(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("412F")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val pct = (a * 100f) / 255f
            fuelFloat.value = pct
            _fuelLevel.value = "${pct.toInt()}%"
        }
    }

    private fun parseVoltage(voltStr: String) {
        val num = voltStr.replace(Regex("[^0-9.]"), "")
        num.toFloatOrNull()?.let { v ->
            batteryFloat.value = v
            _batteryVoltage.value = String.format("%.1f V", v)
        }
    }

    
    private fun parseMap(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("410B")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            mapFloat.value = a * 0.145038f // kPa to psi
        }
    }
    private fun parseStft(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4106")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            stftFloat.value = (a - 128) * 100f / 128f
        }
    }
    private fun parseLtft(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4107")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            ltftFloat.value = (a - 128) * 100f / 128f
        }
    }
    private fun parseAmbient(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4146")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val c = a - 40f
            ambientFloat.value = (c * 9f/5f) + 32f
        }
    }
    private fun parseFuelPress(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("410A")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            fuelPressFloat.value = (a * 3) * 0.145038f
        }
    }
    private fun parseBaro(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4133")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            baroFloat.value = a * 0.145038f
        }
    }
    private fun parseOil(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("415C")
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val c = a - 40f
            val f = (c * 9f/5f) + 32f
            oilFloat.value = f
            if (f > peakOil.value) peakOil.value = f
        }
    }
    
    private fun parseAfr(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("4144")
        if (idx != -1 && clean.length >= idx + 8) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val b = clean.substring(idx + 6, idx + 8).toInt(16)
            val ratio = ((a * 256) + b) / 32768f
            afrFloat.value = ratio * 14.7f
        }
    }
    private fun parseO2(hexResponse: String, flow: MutableStateFlow<Float>) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("411") // Matches 4114 or 4118
        if (idx != -1 && clean.length >= idx + 6) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            flow.value = a / 200f
        }
    }
    private fun parseRunTime(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("411F")
        if (idx != -1 && clean.length >= idx + 8) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val b = clean.substring(idx + 6, idx + 8).toInt(16)
            runTimeFloat.value = ((a * 256) + b) / 60f // In minutes
        }
    }
    private fun parseTpms(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("612A")
        if (idx != -1 && clean.length >= idx + 12) {
            try {
                // Toyota TPMS varies wildly. Usually 4 bytes represent pressure in kPa * 0.25
                val lf = clean.substring(idx + 4, idx + 6).toInt(16)
                val rf = clean.substring(idx + 6, idx + 8).toInt(16)
                val lr = clean.substring(idx + 8, idx + 10).toInt(16)
                val rr = clean.substring(idx + 10, idx + 12).toInt(16)
                
                // Assuming standard conversion: (hex * 0.25) kPa to PSI = * 0.03625
                tireLFFloat.value = lf * 0.25f * 0.145038f
                tireRFFloat.value = rf * 0.25f * 0.145038f
                tireLRFloat.value = lr * 0.25f * 0.145038f
                tireRRFloat.value = rr * 0.25f * 0.145038f
            } catch(e:Exception){}
        }
    }

    private fun parseCat(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("413C")
        if (idx != -1 && clean.length >= idx + 8) {
            val a = clean.substring(idx + 4, idx + 6).toInt(16)
            val b = clean.substring(idx + 6, idx + 8).toInt(16)
            val c = ((a * 256) + b) / 10f - 40f
            val f = (c * 9f/5f) + 32f
            catFloat.value = f
            if (f > peakCat.value) peakCat.value = f
        }
    }

    
    private fun parseToyotaTransmissionTemps(hexResponse: String) {
        val clean = hexResponse.replace(Regex("[^A-F0-9]"), "")
        val idx = clean.indexOf("6182")
        if (idx != -1 && clean.length >= idx + 12) {
            try {
                val a = clean.substring(idx + 4, idx + 6).toInt(16)
                val b = clean.substring(idx + 6, idx + 8).toInt(16)
                val panC = (((a * 256) + b) * 7f / 100f) - 40f
                val panF = (panC * 9f / 5f) + 32f
                transPanFloat.value = panF
                if (panF > peakTransPan.value) peakTransPan.value = panF
                _transPanTemp.value = "${panF.toInt()}°F"

                val c = clean.substring(idx + 8, idx + 10).toInt(16)
                val d = clean.substring(idx + 10, idx + 12).toInt(16)
                val tcC = (((c * 256) + d) * 7f / 100f) - 40f
                val tcF = (tcC * 9f / 5f) + 32f
                transTCFloat.value = tcF
                if (tcF > peakTransTC.value) peakTransTC.value = tcF
                _transConverterTemp.value = "${tcF.toInt()}°F"
            } catch (_: Exception) {}
        }
    }

    fun readTroubleCodes(onResult: (List<Pair<String, String>>) -> Unit) {
        if (isDemoRunning || socket == null) {
            // Demo DTC response
            val demoCodes = listOf(
                "P0420" to (toyotaDtcDescriptions["P0420"] ?: "Catalytic Converter"),
                "P0705" to (toyotaDtcDescriptions["P0705"] ?: "Trans Range Sensor")
            )
            onResult(demoCodes)
            return
        }

        Thread {
            val codes = mutableListOf<Pair<String, String>>()
            try {
                val resp = sendCommand("03\r")
                val clean = resp.replace(Regex("[^A-F0-9]"), "")
                // Standard OBD 03 response parsing
                if (clean.startsWith("43")) {
                    val codeBody = clean.substring(2)
                    for (i in 0 until codeBody.length step 4) {
                        if (i + 4 <= codeBody.length) {
                            val chunk = codeBody.substring(i, i + 4)
                            if (chunk != "0000") {
                                val code = "P$chunk"
                                val desc = toyotaDtcDescriptions[code] ?: "Diagnostic Fault Code"
                                codes.add(code to desc)
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
            onResult(codes)
        }.start()
    }

    fun clearTroubleCodes(onFinished: (Boolean) -> Unit) {
        if (isDemoRunning || socket == null) {
            onFinished(true)
            return
        }

        Thread {
            var success = false
            try {
                val resp = sendCommand("04\r")
                success = resp.contains("OK") || resp.contains("44")
            } catch (_: Exception) {}
            onFinished(success)
        }.start()
    }

    fun stopDemoMode() {
        isDemoRunning = false
    }

    fun startDemoMode() {
        if (isDemoRunning) return
        disconnect()
        isDemoRunning = true
        _connectionState.value = ConnectionState.CONNECTED
        _statusMessage.value = "Demo Mode (Tundra 5.7L Active)"

        Thread {
            var speedVal = 0.0
            var rpmVal: Double
            var gearIdx: Int
            val gears = listOf("1st", "2nd", "3rd", "4th", "5th", "6th OD")
            var transPan = 182.0
            var transTC = 188.0
            var coolant = 192.0
            var accelerating = true

            while (isDemoRunning) {
                if (accelerating) {
                    speedVal += 2.2
                    if (speedVal >= 72.0) accelerating = false
                } else {
                    speedVal -= 1.6
                    if (speedVal <= 0.0) {
                        speedVal = 0.0
                        accelerating = true
                    }
                }

                gearIdx = when {
                    speedVal < 14 -> 1
                    speedVal < 26 -> 2
                    speedVal < 38 -> 3
                    speedVal < 48 -> 4
                    speedVal < 58 -> 5
                    else -> 6
                }
                _currentGear.value = if (speedVal == 0.0) "STOP (IDLE)" else gears[gearIdx - 1]

                val baseRpm = when (gearIdx) {
                    1 -> 850 + (speedVal * 95)
                    2 -> 1150 + ((speedVal - 14) * 65)
                    3 -> 1250 + ((speedVal - 26) * 50)
                    4 -> 1350 + ((speedVal - 38) * 40)
                    5 -> 1450 + ((speedVal - 48) * 32)
                    else -> 1550 + ((speedVal - 58) * 22)
                }
                rpmVal = baseRpm + (if (accelerating) 420 else -160) + (Math.random() * 30 - 15)
                rpmVal = rpmVal.coerceIn(650.0, 5200.0)

                if (accelerating) {
                    transTC += 0.5
                    transPan += 0.1
                } else {
                    transTC -= 0.35
                    transPan -= 0.05
                }
                transPan = transPan.coerceIn(180.0, 222.0)
                transTC = transTC.coerceIn(184.0, 238.0)
                coolant = (coolant + (Math.random() * 0.4 - 0.2)).coerceIn(190.0, 202.0)

                val load = if (accelerating) (45 + (Math.random() * 25)).toFloat() else (16 + (Math.random() * 8)).toFloat()
                val volts = (13.9 + (Math.random() * 0.3)).toFloat()

                // Numerical Floats
                speedFloat.value = speedVal.toFloat()
                rpmFloat.value = rpmVal.toFloat()
                transPanFloat.value = transPan.toFloat()
                transTCFloat.value = transTC.toFloat()
                coolantFloat.value = coolant.toFloat()
                loadFloat.value = load
                batteryFloat.value = volts
                fuelFloat.value = 73f
                throttleFloat.value = (load * 0.85f).coerceIn(0f, 100f)
                mapFloat.value = (4.5f + (load * 0.15f)).coerceIn(4f, 22f)
                baroFloat.value = 14.5f
                stftFloat.value = (Math.random() * 6 - 3).toFloat()
                ltftFloat.value = (Math.random() * 4 - 2).toFloat()
                afrFloat.value = 14.7f + (Math.random() * 0.4 - 0.2).toFloat()
                catFloat.value = 800f + (speedVal * 4.5f).toFloat()
                timingFloat.value = (Math.random() * 20 + 10).toFloat()
                fuelPressFloat.value = (40f + Math.random() * 5).toFloat()
                oilFloat.value = coolant.toFloat() + 15f
                o2B1S1Float.value = (Math.random() * 0.8 + 0.1).toFloat()
                o2B2S1Float.value = (Math.random() * 0.8 + 0.1).toFloat()
                runTimeFloat.value += (0.25f / 60f)
                tireLFFloat.value = 35f + (Math.random() * 1.5 - 0.75).toFloat()
                tireRFFloat.value = 35f + (Math.random() * 1.5 - 0.75).toFloat()
                tireLRFloat.value = 34f + (Math.random() * 1.5 - 0.75).toFloat()
                tireRRFloat.value = 34f + (Math.random() * 1.5 - 0.75).toFloat()

                // Track Peaks
                if (speedVal.toFloat() > peakSpeed.value) peakSpeed.value = speedVal.toFloat()
                if (rpmVal.toFloat() > peakRpm.value) peakRpm.value = rpmVal.toFloat()
                if (transPan.toFloat() > peakTransPan.value) peakTransPan.value = transPan.toFloat()
                if (transTC.toFloat() > peakTransTC.value) peakTransTC.value = transTC.toFloat()
                if (coolant.toFloat() > peakCoolant.value) peakCoolant.value = coolant.toFloat()

                // Display Text
                _speed.value = "${speedVal.toInt()} MPH"
                _engineRpm.value = String.format("%,d RPM", rpmVal.toInt())
                _transPanTemp.value = String.format("%.0f°F", transPan)
                _transConverterTemp.value = String.format("%.0f°F", transTC)
                _coolantTemp.value = String.format("%.0f°F", coolant)
                _engineLoad.value = "${load.toInt()}%"
                _batteryVoltage.value = String.format("%.1f V", volts)
                _fuelLevel.value = "73%"

                checkWarnings()
                updateLaunchTimer(speedVal.toFloat())

                Thread.sleep(250)
            }
        }.start()
    }
}

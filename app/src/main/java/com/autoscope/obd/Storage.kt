package com.autoscope.obd

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileWriter
import java.io.IOException

/** Saved drives and tows. */
class TripStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "trips.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE trips (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL,
                is_tow_log INTEGER NOT NULL, towed INTEGER NOT NULL,
                miles REAL NOT NULL, gallons REAL NOT NULL,
                peak_pan REAL, peak_converter REAL, peak_coolant REAL,
                hot_seconds INTEGER NOT NULL, max_pan_rise REAL,
                cruise_pan REAL, cruise_coolant REAL, cruise_ltft REAL, crank_volts REAL)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun save(trip: TripSummary): Long {
        val row = ContentValues().apply {
            fun real(key: String, v: Float) = if (v.isNaN()) putNull(key) else put(key, v)
            put("start_ms", trip.startMs)
            put("end_ms", trip.endMs)
            put("is_tow_log", trip.isTowLog)
            put("towed", trip.towed)
            put("miles", trip.miles)
            put("gallons", trip.gallons)
            real("peak_pan", trip.peakPan)
            real("peak_converter", trip.peakConverter)
            real("peak_coolant", trip.peakCoolant)
            put("hot_seconds", trip.hotSeconds)
            real("max_pan_rise", trip.maxPanRise)
            real("cruise_pan", trip.cruisePan)
            real("cruise_coolant", trip.cruiseCoolant)
            real("cruise_ltft", trip.cruiseLtft)
            real("crank_volts", trip.crankVolts)
        }
        if (trip.id != 0L && writableDatabase.update("trips", row, "id = ?", arrayOf(trip.id.toString())) == 1) return trip.id
        return writableDatabase.insertOrThrow("trips", null, row)
    }

    /** Newest first. */
    fun recent(limit: Int = 50): List<TripSummary> =
        readableDatabase.query("trips", null, null, null, null, null, "start_ms DESC, id DESC", limit.toString()).use { c ->
            generateSequence { if (c.moveToNext()) read(c) else null }.toList()
        }

    private fun read(c: Cursor): TripSummary {
        fun long(name: String) = c.getLong(c.getColumnIndexOrThrow(name))
        fun double(name: String) = c.getDouble(c.getColumnIndexOrThrow(name))
        fun real(name: String) = c.getColumnIndexOrThrow(name).let { if (c.isNull(it)) Float.NaN else c.getFloat(it) }
        return TripSummary(
            long("id"), long("start_ms"), long("end_ms"), long("is_tow_log") == 1L, long("towed") == 1L,
            double("miles"), double("gallons"), real("peak_pan"), real("peak_converter"), real("peak_coolant"),
            long("hot_seconds").toInt(), real("max_pan_rise"), real("cruise_pan"), real("cruise_coolant"),
            real("cruise_ltft"), real("crank_volts")
        )
    }
}

object AppSettings {
    private lateinit var prefs: SharedPreferences

    val voiceAlerts = MutableStateFlow(true)
    /** 2021 Tundras came with a 26.4 or a 38 gallon tank. */
    val tankGallons = MutableStateFlow(38f)
    val customPids = MutableStateFlow(CustomPid.DEFAULTS)
    var adapterAddress: String?
        get() = prefs.getString("adapter_address", null)
        set(value) = prefs.edit().putString("adapter_address", value).apply()

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("autoscope_settings", Context.MODE_PRIVATE)
        voiceAlerts.value = prefs.getBoolean("voice_alerts", true)
        tankGallons.value = prefs.getFloat("tank_gallons", 38f)
        ObdManager.isMetric.value = prefs.getBoolean("metric", false)
        customPids.value = prefs.getString("custom_pids", null)?.let(::pidsFromJson)?.let(CustomPid::withNewDefaults) ?: CustomPid.DEFAULTS
    }

    fun toggleVoice() {
        voiceAlerts.value = !voiceAlerts.value
        prefs.edit().putBoolean("voice_alerts", voiceAlerts.value).apply()
    }

    fun toggleTank() {
        tankGallons.value = if (tankGallons.value > 30f) 26.4f else 38f
        prefs.edit().putFloat("tank_gallons", tankGallons.value).apply()
    }

    fun toggleMetric() {
        ObdManager.isMetric.value = !ObdManager.isMetric.value
        prefs.edit().putBoolean("metric", ObdManager.isMetric.value).apply()
    }

    fun saveCustomPid(pid: CustomPid) {
        val list = customPids.value
        storePids(if (list.any { it.id == pid.id }) list.map { if (it.id == pid.id) pid else it } else list + pid)
    }

    fun deleteCustomPid(id: String) = storePids(customPids.value.filter { it.id != id })

    fun restoreDefaultPids() =
        storePids(CustomPid.DEFAULTS + customPids.value.filter { c -> CustomPid.DEFAULTS.none { it.id == c.id } })

    private fun storePids(list: List<CustomPid>) {
        customPids.value = list
        prefs.edit().putString("custom_pids", pidsToJson(list)).apply()
    }

    fun pidsToJson(list: List<CustomPid>): String = JSONArray(list.map { p ->
        JSONObject()
            .put("id", p.id).put("name", p.name).put("header", p.header).put("request", p.request)
            .put("formula", p.formula).put("unit", p.unit.name).put("target", p.target?.name ?: "")
            .put("enabled", p.enabled).put("before", p.before).put("after", p.after)
    }).toString()

    /** Null if the stored text can't be read, so the defaults are used instead. */
    fun pidsFromJson(text: String): List<CustomPid>? = runCatching {
        val array = JSONArray(text)
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            CustomPid(
                o.getString("id"), o.getString("name"), o.getString("header"), o.getString("request"),
                o.getString("formula"), FormulaUnit.valueOf(o.getString("unit")),
                Sensor.values().find { it.name == o.getString("target") },
                o.getBoolean("enabled"), o.getString("before"), o.getString("after")
            )
        }.filter { it.problem() == null }
    }.getOrNull()
}

/** Writes one CSV row per polling round. Blank cells mean no data. Always in °F, mph and psi. */
object CsvLogger {
    val isLogging = MutableStateFlow(false)
    val path = MutableStateFlow("")
    private var writer: FileWriter? = null

    @Synchronized
    fun start(context: Context) {
        if (isLogging.value) return
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: throw IOException("Storage unavailable")
        dir.mkdirs()
        val file = File(dir, "TundraScope_Log_${System.currentTimeMillis()}.csv")
        writer = FileWriter(file).apply {
            append("Timestamp,Gear shown," + Sensor.values().joinToString(",") { s ->
                val unit = Units.label(s.quantity, false)
                if (unit.isEmpty()) s.name else "${s.name} ($unit)"
            } + ",Demo\n")
        }
        path.value = file.absolutePath
        isLogging.value = true
        ObdManager.logger = ::write
    }

    @Synchronized
    private fun write(nowMs: Long) {
        val w = writer ?: return
        try {
            w.append("$nowMs,${ObdManager.currentGear.value}")
            for (s in Sensor.values()) w.append(',').append(ObdManager[s].let { if (it.isNaN()) "" else it.toString() })
            w.append(if (ObdManager.isDemo.value) ",yes" else ",no").append('\n').flush()
        } catch (_: IOException) {
            stop()
        }
    }

    @Synchronized
    fun stop() {
        ObdManager.logger = null
        try { writer?.close() } catch (_: IOException) {}
        writer = null
        isLogging.value = false
    }
}

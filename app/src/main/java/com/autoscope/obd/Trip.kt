package com.autoscope.obd

import kotlin.math.abs
import kotlin.math.sqrt

/** One drive, or one tow within a drive. NaN means the value was never seen. */
data class TripSummary(
    val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val isTowLog: Boolean,
    val towed: Boolean,
    val miles: Double,
    val gallons: Double,
    val peakPan: Float,
    val peakConverter: Float,
    val peakCoolant: Float,
    val hotSeconds: Int,
    val maxPanRise: Float,
    val cruisePan: Float,
    val cruiseCoolant: Float,
    val cruiseLtft: Float,
    val crankVolts: Float
) {
    val mpg: Float get() = if (gallons > 0.01) (miles / gallons).toFloat() else Float.NaN
    val minutes: Int get() = ((endMs - startMs) / 60_000).toInt()
}

/** Builds a [TripSummary] from live readings. */
class TripAccumulator(private val startMs: Long, private val isTowLog: Boolean = false) {
    private class Mean {
        private var sum = 0.0
        private var n = 0
        fun add(v: Float) { if (!v.isNaN()) { sum += v; n++ } }
        fun value() = if (n >= 30) (sum / n).toFloat() else Float.NaN
    }

    private var lastMs = startMs
    private var lastMph = Float.NaN
    private var lastMaf = Float.NaN
    private var peakPan = Float.NaN
    private var peakConverter = Float.NaN
    private var peakCoolant = Float.NaN
    private var hotMs = 0L
    private var maxPanRise = Float.NaN
    private var crankVolts = Float.NaN
    private val pan = Mean()
    private val coolant = Mean()
    private val ltft = Mean()

    var towed = isTowLog
    var miles = 0.0; private set
    var gallons = 0.0; private set

    class Sample(
        val mph: Float, val rpm: Float, val maf: Float, val pan: Float, val converter: Float,
        val coolant: Float, val ltft: Float, val volts: Float, val panRise: Float
    )

    /** Returns the miles added by this sample. */
    fun add(nowMs: Long, s: Sample): Double {
        val dt = nowMs - lastMs
        var added = 0.0
        // Don't invent distance across a dropped connection.
        if (dt in 1..MAX_GAP_MS) {
            val hours = dt / 3_600_000.0
            if (!s.mph.isNaN() && !lastMph.isNaN()) added = (s.mph + lastMph) / 2.0 * hours
            if (!s.maf.isNaN() && !lastMaf.isNaN()) gallons += (s.maf + lastMaf) / 2.0 / GRAMS_PER_SEC_PER_GPH * hours
            if (s.pan > AlertEngine.PAN_HOT) hotMs += dt
        }
        miles += added
        peakPan = maxKnown(peakPan, s.pan)
        peakConverter = maxKnown(peakConverter, s.converter)
        peakCoolant = maxKnown(peakCoolant, s.coolant)
        maxPanRise = maxKnown(maxPanRise, s.panRise)
        // Lowest voltage with the engine not yet running is the dip while the starter turns.
        if (s.rpm < 400f && !s.volts.isNaN()) crankVolts = if (crankVolts.isNaN()) s.volts else minOf(crankVolts, s.volts)
        // Compare like with like: only a warmed-up engine at road speed counts towards the averages.
        if (s.coolant > 170f && s.mph > 30f) {
            pan.add(s.pan); coolant.add(s.coolant); ltft.add(s.ltft)
        }
        lastMs = nowMs
        lastMph = s.mph
        lastMaf = s.maf
        return added
    }

    fun summary(id: Long = 0) = TripSummary(
        id, startMs, lastMs, isTowLog, towed, miles, gallons, peakPan, peakConverter, peakCoolant,
        (hotMs / 1000).toInt(), maxPanRise, pan.value(), coolant.value(), ltft.value(), crankVolts
    )

    companion object {
        const val MAX_GAP_MS = 5_000L
        /** Airflow in g/s for one gallon per hour of gasoline at 14.7:1. */
        const val GRAMS_PER_SEC_PER_GPH = 11.43

        fun maxKnown(a: Float, b: Float) = if (a.isNaN()) b else if (b.isNaN()) a else maxOf(a, b)

        fun liveMpg(mph: Float, maf: Float): Float =
            if (maf > 0f) (GRAMS_PER_SEC_PER_GPH * mph / maf).toFloat() else Float.NaN
    }
}

/** Compares a drive with this truck's own history. */
object HealthAnalysis {
    const val MIN_HISTORY = 5

    private class Metric(
        val name: String,
        val value: (TripSummary) -> Float,
        /** Smallest change worth mentioning, however consistent past drives were. */
        val minDelta: Float,
        val onlyLower: Boolean = false,
        val onlyHigher: Boolean = false,
        val hint: String,
        val format: (Float, Boolean) -> String
    )

    private fun temp(v: Float, metric: Boolean) = Units.text(Quantity.TEMPERATURE, v, metric)
    private val METRICS = listOf(
        Metric("Coolant while cruising", { it.cruiseCoolant }, 8f, hint = "Check thermostat, coolant level and fan clutch.", format = ::temp),
        Metric("Trans pan while cruising", { it.cruisePan }, 12f, onlyHigher = true, hint = "Check fluid level and cooler airflow.", format = ::temp),
        Metric("Long-term fuel trim", { it.cruiseLtft }, 5f, hint = "Look for vacuum leaks, a dirty airflow sensor or fuel pressure.", format = { v, _ -> "%+.1f%%".format(v) }),
        Metric("Cranking voltage", { it.crankVolts }, 0.5f, onlyLower = true, hint = "Battery may be weakening. Have it load tested.", format = { v, _ -> "%.1f V".format(v) }),
        Metric("Fuel economy", { it.mpg }, 2f, onlyLower = true, hint = "Check tire pressure, brakes and air filter.", format = { v, _ -> "%.1f mpg".format(v) })
    )

    fun analyze(current: TripSummary, history: List<TripSummary>, metric: Boolean): List<String> {
        // Towing runs hotter and thirstier, so only compare drives of the same kind.
        val peers = history.filter { it.id != current.id && !it.isTowLog && it.towed == current.towed }
        val findings = METRICS.mapNotNull { m ->
            val now = m.value(current)
            val past = peers.map(m.value).filter { !it.isNaN() }
            if (now.isNaN() || past.size < MIN_HISTORY) return@mapNotNull null
            val mean = past.average().toFloat()
            val sd = sqrt(past.sumOf { ((it - mean) * (it - mean)).toDouble() } / (past.size - 1)).toFloat()
            val delta = now - mean
            val wrongWay = (m.onlyLower && delta > 0) || (m.onlyHigher && delta < 0)
            if (wrongWay || abs(delta) < maxOf(m.minDelta, 2.5f * sd)) null
            else "${m.name} is ${m.format(now, metric)}, usually ${m.format(mean, metric)}. ${m.hint}"
        }.toMutableList()

        // Limits that matter even without any history.
        if (current.crankVolts < 9.6f) findings += "Battery dropped to ${"%.1f".format(current.crankVolts)} V while cranking. Below 9.6 V suggests a weak battery."
        if (abs(current.cruiseLtft) > 10f) findings += "Long-term fuel trim is ${"%+.1f".format(current.cruiseLtft)}%. Beyond 10% usually means a fuel or air problem."
        return findings
    }

    /** Distance-weighted fuel economy over recent drives. */
    fun typicalMpg(history: List<TripSummary>): Float {
        val drives = history.filter { !it.isTowLog && it.miles > 1 && it.gallons > 0.05 }.take(10)
        val gallons = drives.sumOf { it.gallons }
        return if (gallons > 0) (drives.sumOf { it.miles } / gallons).toFloat() else Float.NaN
    }

    fun milesToEmpty(fuelPercent: Float, tankGallons: Float, mpg: Float): Float = fuelPercent / 100f * tankGallons * mpg
}

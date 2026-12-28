package com.autoscope.obd

enum class Severity { ADVISORY, WARNING, CRITICAL }

data class Alert(val id: String, val severity: Severity, val text: String, val spoken: String)

/** Least-squares slope over a sliding window, so one noisy reading can't look like a trend. */
class TrendTracker(private val windowMs: Long = 120_000, private val minSpanMs: Long = 60_000) {
    private val points = ArrayDeque<Pair<Long, Float>>()

    fun add(nowMs: Long, value: Float) {
        if (value.isNaN()) return
        if (points.isNotEmpty() && nowMs - points.last().first < 1_000) return
        points.addLast(nowMs to value)
        while (nowMs - points.first().first > windowMs) points.removeFirst()
    }

    fun clear() = points.clear()

    /** Units per minute, or NaN until there is enough history. */
    fun perMinute(): Float {
        if (points.size < 5 || points.last().first - points.first().first < minSpanMs) return Float.NaN
        val t0 = points.first().first
        val xs = points.map { (it.first - t0) / 60_000.0 }
        val mx = xs.average()
        val my = points.map { it.second.toDouble() }.average()
        val num = points.indices.sumOf { (xs[it] - mx) * (points[it].second - my) }
        val den = xs.sumOf { (it - mx) * (it - mx) }
        return (num / den).toFloat()
    }
}

/**
 * Decides which single alert matters most right now. An alert stays on until the reading drops
 * a few degrees below its limit, so it doesn't flicker around the threshold.
 */
class AlertEngine {
    private val panTrend = TrendTracker()
    private val active = mutableSetOf<String>()
    private val dismissedUntil = mutableMapOf<String, Long>()
    private var warmSince: Long? = null

    val panRisePerMinute: Float get() = panTrend.perMinute()

    fun reset() {
        panTrend.clear()
        active.clear()
        dismissedUntil.clear()
        warmSince = null
    }

    fun dismiss(id: String, nowMs: Long) {
        dismissedUntil[id] = nowMs + SNOOZE_MS
        // Don't answer a dismissed overheat warning with a milder one about the same reading.
        if (id in PAN_ALERTS) for (milder in PAN_ALERTS.drop(PAN_ALERTS.indexOf(id))) dismissedUntil[milder] = nowMs + SNOOZE_MS
    }

    fun evaluate(nowMs: Long, pan: Float, converter: Float, coolant: Float, towMode: Boolean, metric: Boolean): Alert? {
        panTrend.add(nowMs, pan)
        fun temp(f: Float) = Units.text(Quantity.TEMPERATURE, f, metric)
        fun degrees(f: Float) = "${Units.number(Quantity.TEMPERATURE, f, metric)} degrees"

        val rise = panTrend.perMinute()
        val minutesToLimit = if (rise > 0f) (PAN_CRITICAL - pan) / rise else Float.NaN
        val risingFast = towMode && pan >= PAN_TREND_FLOOR && pan <= PAN_CRITICAL && minutesToLimit <= MINUTES_AHEAD

        // If the coolant has been hot for a while, the transmission can't still be cold.
        warmSince = if (coolant > 170f) warmSince ?: nowMs else null
        val panImplausible = pan < 60f && warmSince?.let { nowMs - it > 10 * 60_000 } == true

        val candidates = listOfNotNull(
            limit("pan_critical", pan, PAN_CRITICAL, Severity.CRITICAL) {
                Alert(it, Severity.CRITICAL, "CRITICAL: TRANS PAN OVERHEAT (${temp(pan)}) - DOWNSHIFT / STOP",
                    "Critical. Transmission at ${degrees(pan)}. Downshift or stop.")
            },
            limit("converter", converter, 235f, Severity.WARNING) {
                Alert(it, Severity.WARNING, "WARNING: CONVERTER TEMP HIGH (${temp(converter)}) - EASE LOAD",
                    "Torque converter hot, ${degrees(converter)}. Ease off.")
            },
            limit("coolant", coolant, 225f, Severity.WARNING) {
                Alert(it, Severity.WARNING, "WARNING: ENGINE COOLANT HIGH (${temp(coolant)})",
                    "Engine coolant hot, ${degrees(coolant)}.")
            },
            if (risingFast) {
                val delta = Units.convert(Quantity.TEMPERATURE, rise + 32f, metric).let { if (metric) it else rise }
                val minutes = minutesToLimit.toInt().coerceAtLeast(1)
                val unit = Units.label(Quantity.TEMPERATURE, metric)
                Alert("pan_rising", Severity.WARNING,
                    "TRANS PAN RISING ${"%.0f".format(delta)}$unit/MIN - ${temp(PAN_CRITICAL)} IN ABOUT $minutes MIN",
                    "Transmission heating up. About $minutes ${if (minutes == 1) "minute" else "minutes"} to the limit.")
            } else null,
            limit("pan_warm", pan, 212f, Severity.ADVISORY) {
                Alert(it, Severity.ADVISORY, "ADVISORY: Trans pan running warm (${temp(pan)})",
                    "Transmission running warm, ${degrees(pan)}.")
            },
            if (panImplausible) Alert("pan_implausible", Severity.ADVISORY,
                "CHECK SENSOR: Trans pan reads ${temp(pan)} with a hot engine. Its formula may be wrong.",
                "Transmission temperature reading looks wrong.") else null
        )
        return candidates.firstOrNull { nowMs >= (dismissedUntil[it.id] ?: 0L) }
    }

    private fun limit(id: String, value: Float, limit: Float, severity: Severity, build: (String) -> Alert): Alert? {
        val threshold = if (id in active) limit - HYSTERESIS else limit
        if (value > threshold) {
            active += id
            return build(id)
        }
        active -= id
        // A dismissed alert that has properly cleared should warn again next time.
        if (severity != Severity.ADVISORY) dismissedUntil -= id
        return null
    }

    companion object {
        const val PAN_CRITICAL = 220f
        const val PAN_HOT = 212f
        private const val PAN_TREND_FLOOR = 190f
        private const val MINUTES_AHEAD = 5f
        private const val HYSTERESIS = 4f
        private const val SNOOZE_MS = 5 * 60_000L
        /** Most serious first. */
        private val PAN_ALERTS = listOf("pan_critical", "pan_rising", "pan_warm")
    }
}

/** 0-60 mph timer. Interpolates between readings because the vehicle only reports whole km/h. */
class LaunchTimer {
    private var lastMs = 0L
    private var lastMph = Float.NaN
    private var startMs = 0L

    var isTiming = false; private set
    var state = "ARMED"; private set
    var elapsed = 0f; private set
    var best: Float? = null; private set

    fun update(nowMs: Long, mph: Float) {
        if (mph.isNaN()) return
        if (nowMs - lastMs !in 0..MAX_GAP_MS) {
            // Without readings in between there's no telling when the truck moved off.
            lastMph = Float.NaN
            if (isTiming) {
                isTiming = false
                state = "ARMED"
            }
        }
        when {
            mph <= 0.5f -> {
                isTiming = false
                state = "ARMED (LAUNCH READY)"
            }
            !isTiming && lastMph <= 0.5f -> {
                isTiming = true
                startMs = lastMs
                state = "LAUNCHING..."
            }
        }
        if (isTiming) {
            elapsed = (nowMs - startMs) / 1000f
            if (mph >= 60f) {
                val fraction = (60f - lastMph) / (mph - lastMph)
                // Subtract the clock values first: a Float can't hold them to better than two minutes.
                elapsed = ((lastMs - startMs) + fraction * (nowMs - lastMs)) / 1000f
                isTiming = false
                state = "PASSED 60: %.2fs".format(elapsed)
                best = minOf(best ?: elapsed, elapsed)
            } else if (elapsed > 30f) {
                isTiming = false
                state = "TIMEOUT"
            }
        }
        lastMs = nowMs
        lastMph = mph
    }

    private companion object {
        const val MAX_GAP_MS = 3_000L
    }
}

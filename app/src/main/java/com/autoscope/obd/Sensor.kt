package com.autoscope.obd

import java.util.Locale

enum class Quantity { SPEED, TEMPERATURE, PRESSURE, PERCENT, RPM, VOLTS, SENSOR_VOLTS, MASS_FLOW, ANGLE, MINUTES, AIR_FUEL }

private fun word(b: IntArray) = b[0] * 256 + b[1]
private fun cToF(c: Float) = c * 9f / 5f + 32f
private fun percent(b: IntArray) = b[0] * 100f / 255f
private fun trim(b: IntArray) = (b[0] - 128) * 100f / 128f
private fun kpaToPsi(kpa: Float) = kpa * 0.145038f
private val NOT_A_PID: (IntArray) -> Float = { Float.NaN }

/**
 * Everything the app can display. Values are always held in imperial units (mph, °F, psi);
 * [Units] converts for display only, so alerts and trip maths never depend on the chosen units.
 *
 * [pid] is the standard mode 01 PID. Sensors without one come from the adapter itself (battery)
 * or from an editable [CustomPid] (transmission and tires).
 */
enum class Sensor(
    val pid: String?,
    val byteCount: Int,
    val quantity: Quantity,
    val decode: (IntArray) -> Float
) {
    RPM("0C", 2, Quantity.RPM, { word(it) / 4f }),
    SPEED("0D", 1, Quantity.SPEED, { it[0] * 0.621371f }),
    LOAD("04", 1, Quantity.PERCENT, ::percent),
    THROTTLE("11", 1, Quantity.PERCENT, ::percent),
    MAF("10", 2, Quantity.MASS_FLOW, { word(it) / 100f }),
    COOLANT("05", 1, Quantity.TEMPERATURE, { cToF(it[0] - 40f) }),
    INTAKE_AIR("0F", 1, Quantity.TEMPERATURE, { cToF(it[0] - 40f) }),
    AMBIENT("46", 1, Quantity.TEMPERATURE, { cToF(it[0] - 40f) }),
    OIL("5C", 1, Quantity.TEMPERATURE, { cToF(it[0] - 40f) }),
    CATALYST("3C", 2, Quantity.TEMPERATURE, { cToF(word(it) / 10f - 40f) }),
    FUEL_LEVEL("2F", 1, Quantity.PERCENT, ::percent),
    MANIFOLD("0B", 1, Quantity.PRESSURE, { kpaToPsi(it[0].toFloat()) }),
    BAROMETER("33", 1, Quantity.PRESSURE, { kpaToPsi(it[0].toFloat()) }),
    FUEL_PRESSURE("0A", 1, Quantity.PRESSURE, { kpaToPsi(it[0] * 3f) }),
    STFT("06", 1, Quantity.PERCENT, ::trim),
    LTFT("07", 1, Quantity.PERCENT, ::trim),
    AIR_FUEL("44", 2, Quantity.AIR_FUEL, { word(it) / 32768f * 14.7f }),
    TIMING("0E", 1, Quantity.ANGLE, { it[0] / 2f - 64f }),
    O2_B1("14", 2, Quantity.SENSOR_VOLTS, { it[0] / 200f }),
    O2_B2("18", 2, Quantity.SENSOR_VOLTS, { it[0] / 200f }),
    RUN_TIME("1F", 2, Quantity.MINUTES, { word(it) / 60f }),

    BATTERY(null, 0, Quantity.VOLTS, NOT_A_PID),
    TRANS_PAN(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TRANS_CONVERTER(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TIRE_FL(null, 0, Quantity.PRESSURE, NOT_A_PID),
    TIRE_FR(null, 0, Quantity.PRESSURE, NOT_A_PID),
    TIRE_RL(null, 0, Quantity.PRESSURE, NOT_A_PID),
    TIRE_RR(null, 0, Quantity.PRESSURE, NOT_A_PID);

    /** Name shown to the user where there's no gauge title. */
    val label: String
        get() = when (this) {
            RPM -> "Engine speed"
            LOAD -> "Engine load"
            MAF -> "Air flow"
            STFT -> "Short-term fuel trim"
            LTFT -> "Long-term fuel trim"
            MANIFOLD -> "Manifold pressure"
            TIMING -> "Ignition timing"
            TIRE_FL, TIRE_FR, TIRE_RL, TIRE_RR -> "Tire " + name.takeLast(2)
            else -> name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

    companion object {
        /** Needed many times a second for the tachometer, launch timer and fuel use. */
        val FAST = listOf(RPM, SPEED, LOAD, THROTTLE, MAF)
        val SLOW = values().filter { it.pid != null && it !in FAST }
        val CUSTOM_TARGETS = values().filter { it.pid == null && it != BATTERY }
    }
}

/** Display conversion and formatting. NaN means "no data" and always renders as "--". */
object Units {
    const val NO_DATA = "--"

    fun convert(quantity: Quantity, value: Float, metric: Boolean): Float = when {
        !metric -> value
        quantity == Quantity.SPEED -> value / 0.621371f
        quantity == Quantity.TEMPERATURE -> (value - 32f) * 5f / 9f
        quantity == Quantity.PRESSURE -> value / 0.145038f
        else -> value
    }

    fun label(quantity: Quantity, metric: Boolean): String = when (quantity) {
        Quantity.SPEED -> if (metric) "KM/H" else "MPH"
        Quantity.TEMPERATURE -> if (metric) "°C" else "°F"
        Quantity.PRESSURE -> if (metric) "kPa" else "psi"
        Quantity.PERCENT -> "%"
        Quantity.RPM -> "RPM"
        Quantity.VOLTS, Quantity.SENSOR_VOLTS -> "V"
        Quantity.MASS_FLOW -> "g/s"
        Quantity.ANGLE -> "°"
        Quantity.MINUTES -> "min"
        Quantity.AIR_FUEL -> ":1"
    }

    private val NEGATIVE_ZERO = Regex("-0(\\.0+)?")

    /** Values just below zero round to "-0", which looks like a mistake. */
    private fun String.withoutNegativeZero() = if (matches(NEGATIVE_ZERO)) drop(1) else this

    fun whole(value: Float): String = String.format(Locale.US, "%.0f", value).withoutNegativeZero()

    fun number(quantity: Quantity, value: Float, metric: Boolean): String {
        if (value.isNaN()) return NO_DATA
        val v = convert(quantity, value, metric)
        return when (quantity) {
            Quantity.RPM -> String.format(Locale.US, "%,d", v.toInt())
            Quantity.SENSOR_VOLTS -> String.format(Locale.US, "%.2f", v)
            Quantity.VOLTS, Quantity.MASS_FLOW, Quantity.AIR_FUEL, Quantity.ANGLE -> String.format(Locale.US, "%.1f", v)
            Quantity.PRESSURE -> String.format(Locale.US, if (metric) "%.0f" else "%.1f", v)
            else -> whole(v)
        }.withoutNegativeZero()
    }

    fun text(quantity: Quantity, value: Float, metric: Boolean): String {
        val number = number(quantity, value, metric)
        if (number == NO_DATA) return number
        val label = label(quantity, metric)
        val tight = label.startsWith("°") || label == "%" || label == ":1"
        return if (tight) number + label else "$number $label"
    }
}

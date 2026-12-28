package com.autoscope.obd

import java.util.Locale

enum class Quantity {
    SPEED, TEMPERATURE, PRESSURE, PERCENT, RPM, VOLTS, SENSOR_VOLTS, MASS_FLOW, ANGLE, MINUTES, AIR_FUEL,
    TORQUE, FUEL_RATE, DISTANCE, GEAR, LOCKUP,
    G_FORCE, TURN_RATE, ON_OFF, COUNT
}

private fun word(b: IntArray) = b[0] * 256 + b[1]
private fun cToF(c: Float) = c * 9f / 5f + 32f
private fun percent(b: IntArray) = b[0] * 100f / 255f
private fun trim(b: IntArray) = (b[0] - 128) * 100f / 128f
private fun kpaToPsi(kpa: Float) = kpa * 0.145038f
private fun kmToMiles(km: Float) = km * 0.621371f
private fun airFuel(b: IntArray) = word(b) / 32768f * 14.7f
private fun catalyst(b: IntArray) = cToF(word(b) / 10f - 40f)
private val NOT_A_PID: (IntArray) -> Float = { Float.NaN }

/**
 * Everything the app can display. Values are always held in imperial units (mph, °F, psi);
 * [Units] converts for display only, so alerts and trip maths never depend on the chosen units.
 *
 * [pid] is the standard mode 01 PID. Sensors without one come from the adapter itself (battery)
 * from an editable [CustomPid] (transmission, oil, tires and cabin) or from a [ModuleRequest].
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
    CATALYST("3C", 2, Quantity.TEMPERATURE, ::catalyst),
    FUEL_LEVEL("2F", 1, Quantity.PERCENT, ::percent),
    MANIFOLD("0B", 1, Quantity.PRESSURE, { kpaToPsi(it[0].toFloat()) }),
    BAROMETER("33", 1, Quantity.PRESSURE, { kpaToPsi(it[0].toFloat()) }),
    FUEL_PRESSURE("0A", 1, Quantity.PRESSURE, { kpaToPsi(it[0] * 3f) }),
    STFT("06", 1, Quantity.PERCENT, ::trim),
    LTFT("07", 1, Quantity.PERCENT, ::trim),
    AIR_FUEL("44", 2, Quantity.AIR_FUEL, ::airFuel),
    TIMING("0E", 1, Quantity.ANGLE, { it[0] / 2f - 64f }),
    O2_B1("14", 2, Quantity.SENSOR_VOLTS, { it[0] / 200f }),
    O2_B2("18", 2, Quantity.SENSOR_VOLTS, { it[0] / 200f }),
    RUN_TIME("1F", 2, Quantity.MINUTES, { word(it) / 60f }),
    STFT_B2("08", 1, Quantity.PERCENT, ::trim),
    LTFT_B2("09", 1, Quantity.PERCENT, ::trim),
    AIR_FUEL_B1("24", 4, Quantity.AIR_FUEL, ::airFuel),
    AIR_FUEL_B2("28", 4, Quantity.AIR_FUEL, ::airFuel),
    O2_REAR_B1("15", 2, Quantity.SENSOR_VOLTS, { it[0] / 200f }),
    O2_REAR_B2("19", 2, Quantity.SENSOR_VOLTS, { it[0] / 200f }),
    CATALYST_B2("3D", 2, Quantity.TEMPERATURE, ::catalyst),
    CATALYST_REAR_B1("3E", 2, Quantity.TEMPERATURE, ::catalyst),
    CATALYST_REAR_B2("3F", 2, Quantity.TEMPERATURE, ::catalyst),
    ACCELERATOR("49", 1, Quantity.PERCENT, ::percent),
    /** Decodes to a fraction of the engine's reference torque; [ElmSession] turns it into lb-ft. */
    TORQUE("62", 1, Quantity.TORQUE, { (it[0] - 125) / 100f }),
    FUEL_RATE("9D", 4, Quantity.FUEL_RATE, { word(it) / 50f * 14.7f / TripAccumulator.GRAMS_PER_SEC_PER_GPH.toFloat() }),
    ECU_VOLTS("42", 2, Quantity.VOLTS, { word(it) / 1000f }),
    ODOMETER("A6", 4, Quantity.DISTANCE, { kmToMiles((word(it) * 65536L + it[2] * 256 + it[3]) / 10f) }),
    CODES_CLEARED("31", 2, Quantity.DISTANCE, { kmToMiles(word(it).toFloat()) }),

    BATTERY(null, 0, Quantity.VOLTS, NOT_A_PID),
    TRANS_PAN(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TRANS_CONVERTER(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    GEAR(null, 0, Quantity.GEAR, NOT_A_PID),
    LOCKUP(null, 0, Quantity.LOCKUP, NOT_A_PID),
    TURBINE(null, 0, Quantity.RPM, NOT_A_PID),
    OIL(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    CABIN(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TIRE_FL(null, 0, Quantity.PRESSURE, NOT_A_PID),
    TIRE_FR(null, 0, Quantity.PRESSURE, NOT_A_PID),
    TIRE_RL(null, 0, Quantity.PRESSURE, NOT_A_PID),
    TIRE_RR(null, 0, Quantity.PRESSURE, NOT_A_PID),

    // From other control units, read only while a page shows them.
    WHEEL_FL(null, 0, Quantity.SPEED, NOT_A_PID),
    WHEEL_FR(null, 0, Quantity.SPEED, NOT_A_PID),
    WHEEL_RL(null, 0, Quantity.SPEED, NOT_A_PID),
    WHEEL_RR(null, 0, Quantity.SPEED, NOT_A_PID),
    STEERING(null, 0, Quantity.ANGLE, NOT_A_PID),
    SIDE_G(null, 0, Quantity.G_FORCE, NOT_A_PID),
    FORWARD_G(null, 0, Quantity.G_FORCE, NOT_A_PID),
    YAW_RATE(null, 0, Quantity.TURN_RATE, NOT_A_PID),
    BRAKE_PEDAL(null, 0, Quantity.ON_OFF, NOT_A_PID),
    PARKING_BRAKE(null, 0, Quantity.ON_OFF, NOT_A_PID),
    ABS_LIGHT(null, 0, Quantity.ON_OFF, NOT_A_PID),
    BRAKE_LIGHT(null, 0, Quantity.ON_OFF, NOT_A_PID),
    TRACTION_CONTROL(null, 0, Quantity.ON_OFF, NOT_A_PID),
    STABILITY_CONTROL(null, 0, Quantity.ON_OFF, NOT_A_PID),
    ABS_ACTIVE(null, 0, Quantity.ON_OFF, NOT_A_PID),
    CLUSTER_VOLTS(null, 0, Quantity.VOLTS, NOT_A_PID),
    SINCE_OIL_CHANGE(null, 0, Quantity.DISTANCE, NOT_A_PID),
    EVAPORATOR(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    BLOWER(null, 0, Quantity.COUNT, NOT_A_PID),
    AIR_INLET_DOOR(null, 0, Quantity.COUNT, NOT_A_PID),
    AIR_MIX_DOOR(null, 0, Quantity.COUNT, NOT_A_PID),
    AIR_OUTLET_DOOR(null, 0, Quantity.COUNT, NOT_A_PID),
    TIRE_TEMP_FL(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TIRE_TEMP_FR(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TIRE_TEMP_RL(null, 0, Quantity.TEMPERATURE, NOT_A_PID),
    TIRE_TEMP_RR(null, 0, Quantity.TEMPERATURE, NOT_A_PID);

    /** Name shown to the user where there's no gauge title. */
    val label: String
        get() = when (this) {
            RPM -> "Engine speed"
            LOAD -> "Engine load"
            MAF -> "Air flow"
            STFT -> "Short-term fuel trim, bank 1"
            LTFT -> "Long-term fuel trim, bank 1"
            STFT_B2 -> "Short-term fuel trim, bank 2"
            LTFT_B2 -> "Long-term fuel trim, bank 2"
            AIR_FUEL -> "Air/fuel target"
            AIR_FUEL_B1 -> "Air/fuel measured, bank 1"
            AIR_FUEL_B2 -> "Air/fuel measured, bank 2"
            O2_B1 -> "Front O2, bank 1"
            O2_B2 -> "Front O2, bank 2"
            O2_REAR_B1 -> "Rear O2, bank 1"
            O2_REAR_B2 -> "Rear O2, bank 2"
            CATALYST -> "Catalyst front, bank 1"
            CATALYST_B2 -> "Catalyst front, bank 2"
            CATALYST_REAR_B1 -> "Catalyst rear, bank 1"
            CATALYST_REAR_B2 -> "Catalyst rear, bank 2"
            ACCELERATOR -> "Accelerator pedal"
            TORQUE -> "Engine torque"
            ECU_VOLTS -> "Engine computer voltage"
            CODES_CLEARED -> "Driven since codes cleared"
            LOCKUP -> "Converter clutch"
            TURBINE -> "Turbine speed"
            OIL -> "Engine oil"
            MANIFOLD -> "Manifold pressure"
            TIMING -> "Ignition timing"
            TIRE_FL, TIRE_FR, TIRE_RL, TIRE_RR -> "Tire " + name.takeLast(2)
            WHEEL_FL, WHEEL_FR, WHEEL_RL, WHEEL_RR -> "Wheel speed " + name.takeLast(2)
            TIRE_TEMP_FL, TIRE_TEMP_FR, TIRE_TEMP_RL, TIRE_TEMP_RR -> "Tire temperature " + name.takeLast(2)
            STEERING -> "Steering wheel angle"
            SIDE_G -> "Side G-force"
            FORWARD_G -> "Forward G-force"
            YAW_RATE -> "Turning rate"
            ABS_LIGHT -> "ABS warning light"
            BRAKE_LIGHT -> "Brake warning light"
            ABS_ACTIVE -> "ABS working"
            TRACTION_CONTROL -> "Traction control working"
            STABILITY_CONTROL -> "Stability control working"
            CLUSTER_VOLTS -> "Instrument cluster voltage"
            SINCE_OIL_CHANGE -> "Since oil change, per the dash"
            EVAPORATOR -> "A/C evaporator"
            BLOWER -> "Blower level"
            AIR_INLET_DOOR -> "Fresh/recirculate door target"
            AIR_MIX_DOOR -> "Temperature door target"
            AIR_OUTLET_DOOR -> "Vent door target"
            else -> name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

    /** How long a reading may stay on screen without being refreshed. */
    val staleMs: Long
        get() = when {
            this in FAST || this in WATCHED -> 10_000
            this in STABILITY -> 20_000
            this in TIRES || this == CABIN -> 180_000 // read about twice a minute
            else -> 30_000
        }

    companion object {
        /** Needed many times a second for the tachometer, launch timer and fuel use. */
        val FAST = listOf(RPM, SPEED, LOAD, THROTTLE, MAF)
        /** Behind the overheat warnings and the gear display, so read more often than the other slow ones. */
        val WATCHED = setOf(COOLANT, TRANS_PAN, TRANS_CONVERTER, GEAR)
        val TIRES = setOf(TIRE_FL, TIRE_FR, TIRE_RL, TIRE_RR)
        private val FROM_MODULES: Set<Sensor> by lazy { ModuleRequest.ALL.flatMap { it.sensors }.toSet() }
        /** Change quickly, so an old value would mislead. */
        private val STABILITY: Set<Sensor> by lazy { ModuleRequest.ALL.filter { it.module.header == "7B0" }.flatMap { it.sensors }.toSet() }
        val SLOW = values().filter { it.pid != null && it !in FAST }
        val CUSTOM_TARGETS = values().filter { it.pid == null && it != BATTERY && it !in FROM_MODULES }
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
        quantity == Quantity.TORQUE -> value / 0.737562f
        quantity == Quantity.FUEL_RATE -> value * 3.78541f
        quantity == Quantity.DISTANCE -> value / 0.621371f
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
        Quantity.TORQUE -> if (metric) "Nm" else "lb-ft"
        Quantity.FUEL_RATE -> if (metric) "L/h" else "gal/h"
        Quantity.DISTANCE -> if (metric) "km" else "mi"
        Quantity.G_FORCE -> "g"
        Quantity.TURN_RATE -> "°/s"
        Quantity.GEAR, Quantity.LOCKUP, Quantity.ON_OFF, Quantity.COUNT -> ""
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
            Quantity.SENSOR_VOLTS, Quantity.G_FORCE -> String.format(Locale.US, "%.2f", v)
            Quantity.DISTANCE -> String.format(Locale.US, "%,.0f", v)
            Quantity.LOCKUP -> if (v >= 1f) "Locked" else "Open"
            Quantity.ON_OFF -> if (v >= 1f) "On" else "Off"
            Quantity.VOLTS, Quantity.MASS_FLOW, Quantity.AIR_FUEL, Quantity.ANGLE, Quantity.FUEL_RATE -> String.format(Locale.US, "%.1f", v)
            Quantity.PRESSURE -> String.format(Locale.US, if (metric) "%.0f" else "%.1f", v)
            else -> whole(v)
        }.withoutNegativeZero()
    }

    fun text(quantity: Quantity, value: Float, metric: Boolean): String {
        val number = number(quantity, value, metric)
        if (number == NO_DATA) return number
        val label = label(quantity, metric)
        val tight = label.isEmpty() || label.startsWith("°") || label == "%" || label == ":1"
        return if (tight) number + label else "$number $label"
    }
}

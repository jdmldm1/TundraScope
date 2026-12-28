package com.autoscope.obd

import java.util.Locale

/** Units a custom formula can produce. [toImperial] converts to what the rest of the app stores. */
enum class FormulaUnit(val label: String, val toImperial: (Float) -> Float) {
    CELSIUS("°C", { it * 9f / 5f + 32f }),
    FAHRENHEIT("°F", { it }),
    PSI("psi", { it }),
    KPA("kPa", { it * 0.145038f }),
    BAR("bar", { it * 14.5038f }),
    OTHER("", { it })
}

/**
 * A manufacturer-specific reading that can be edited in the app.
 * [before] and [after] are adapter (AT) commands separated by semicolons.
 */
data class CustomPid(
    val id: String,
    val name: String,
    val header: String,
    val request: String,
    val formula: String,
    val unit: FormulaUnit,
    val target: Sensor? = null,
    val enabled: Boolean = true,
    val before: String = "",
    val after: String = ""
) {
    val responseHeader: String
        get() = String.format("%02X", request.take(2).toInt(16) + 0x40) + request.drop(2)

    /** Neither the engine nor the transmission, so the adapter needs extra setup to reach it. */
    val isBodyModule: Boolean get() = isBodyModule(header)

    /** Value in the formula's own unit, or null if the reply doesn't fit. */
    fun evaluate(response: String): Float? {
        val data = ObdDecoder.payload(response, responseHeader) ?: return null
        val value = Formula.parse(formula).getOrNull()?.evaluate(data) ?: return null
        return value.toFloat().takeIf { !it.isNaN() && !it.isInfinite() }
    }

    /** [evaluate] converted for its [target], with impossible values rejected. */
    fun targetValue(value: Float): Float? {
        val imperial = unit.toImperial(value)
        return when {
            // Tire bytes of 00 and FF mean "no reading". They'd decode to -7 and 56.5 psi.
            target in Sensor.TIRES -> imperial.takeIf { it in -2f..56.4f }?.coerceAtLeast(0f)
            target?.quantity == Quantity.TEMPERATURE -> imperial.takeIf { it in -40f..400f }
            target?.quantity == Quantity.PRESSURE -> imperial.takeIf { it in 0f..150f }
            target == Sensor.GEAR -> imperial.takeIf { it in 1f..6f }
            else -> imperial
        }
    }

    fun display(value: Float): String =
        String.format(Locale.US, "%.1f", value) + if (unit.label.isEmpty()) "" else " ${unit.label}"

    /** Null when valid, otherwise a message for the user. */
    fun problem(): String? = when {
        name.isBlank() -> "Enter a name"
        !header.matches(Regex("[0-7][0-9A-F]{2}")) -> "Header must be 3 hex digits, like 7E0"
        !request.matches(Regex("([0-9A-F]{2}){2,4}")) -> "Request must be 2 to 4 hex bytes, like 2182"
        request.take(2) !in READ_ONLY_MODES -> "Only read requests are allowed (modes ${READ_ONLY_MODES.joinToString()})"
        (commands(before) + commands(after)).any { c -> SAFE_COMMANDS.none { c.startsWith(it) } } ->
            "Setup commands must be one of ${SAFE_COMMANDS.joinToString()}"
        else -> Formula.parse(formula).exceptionOrNull()?.message
    }

    companion object {
        fun isBodyModule(header: String) = !header.startsWith("7E")

        /** Services that only read data. Everything that can write, clear or actuate is excluded. */
        val READ_ONLY_MODES = listOf("01", "09", "21", "22")
        private val SAFE_COMMANDS = listOf("ATCEA", "ATCRA", "ATTA", "ATAR", "ATST", "ATFC")

        fun commands(text: String): List<String> =
            text.uppercase().split(';').map { it.replace(" ", "") }.filter { it.isNotEmpty() }

        /**
         * Toyota doesn't publish these. The requests and formulas match replies recorded from 2021 Tundras
         * by the OBDb project (https://github.com/OBDb/Toyota-Tundra, CC BY-SA 4.0).
         *
         * Tires sit behind an extended address (2A), and the last tire arrives in a second frame, so the
         * adapter also has to be told how to ask for that frame.
         */
        val DEFAULTS: List<CustomPid> = listOf(
            CustomPid("trans_pan", "Trans pan temp", "7E0", "2182", "(A*256+B)/256-40", FormulaUnit.CELSIUS, Sensor.TRANS_PAN),
            CustomPid("trans_tc", "Trans converter temp", "7E0", "2182", "(C*256+D)/256-40", FormulaUnit.CELSIUS, Sensor.TRANS_CONVERTER),
            CustomPid("gear", "Gear", "7E0", "2185", "A", FormulaUnit.OTHER, Sensor.GEAR),
            CustomPid("lockup", "Converter clutch (1 = locked)", "7E0", "2185", "B/128", FormulaUnit.OTHER, Sensor.LOCKUP),
            CustomPid("turbine", "Turbine speed (RPM)", "7E0", "2181", "A*50", FormulaUnit.OTHER, Sensor.TURBINE),
            CustomPid("oil", "Engine oil temp", "7E0", "2151", "J-40", FormulaUnit.CELSIUS, Sensor.OIL),
            CustomPid("cabin", "Cabin temp", "7C4", "2121", "A*0.25-6.5", FormulaUnit.CELSIUS, Sensor.CABIN)
        ) + listOf(
            Triple("A", "FL", Sensor.TIRE_FL), Triple("B", "FR", Sensor.TIRE_FR),
            Triple("C", "RL", Sensor.TIRE_RL), Triple("D", "RR", Sensor.TIRE_RR)
        ).map { (variable, corner, sensor) ->
            val module = VehicleModule("Tire pressure", "750", "2A")
            CustomPid(
                "tire_${corner.lowercase()}", "Tire $corner", module.header, "2130", "$variable/58-0.5", FormulaUnit.BAR, sensor,
                before = module.setup, after = module.teardown
            )
        }

        /** A saved list from an older version, plus any built-in sensors added since. Edits are kept. */
        fun withNewDefaults(saved: List<CustomPid>): List<CustomPid> {
            // The first tire sensors shipped switched off with a guessed formula, so replace those.
            fun guessed(p: CustomPid) = p.name.endsWith("(unverified)") && p.formula.endsWith("*0.0172-0.4829")
            val current = saved.map { old -> if (guessed(old)) DEFAULTS.find { it.id == old.id } ?: old else old }
            return current + DEFAULTS.filter { d -> current.none { it.id == d.id } }
        }
    }
}

/** Arithmetic over reply bytes: numbers, A-Z, + - * / and parentheses. */
class Formula private constructor(private val root: (IntArray) -> Double) {

    /** Null if the formula needs more bytes than the reply has, or divides by zero. */
    fun evaluate(data: IntArray): Double? =
        try {
            root(data).takeIf { !it.isNaN() && !it.isInfinite() }
        } catch (_: IndexOutOfBoundsException) {
            null
        }

    companion object {
        fun parse(text: String): Result<Formula> = runCatching {
            val parser = Parser(text.uppercase().replace(" ", ""))
            Formula(parser.parseAll())
        }
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun parseAll(): (IntArray) -> Double {
            require(s.isNotEmpty()) { "Enter a formula" }
            val e = sum()
            require(i == s.length) { "Unexpected '${s[i]}' in formula" }
            return e
        }

        private fun sum(): (IntArray) -> Double {
            var left = product()
            while (i < s.length && s[i] in "+-") {
                val op = s[i++]
                val l = left
                val r = product()
                left = if (op == '+') { d -> l(d) + r(d) } else { d -> l(d) - r(d) }
            }
            return left
        }

        private fun product(): (IntArray) -> Double {
            var left = atom()
            while (i < s.length && s[i] in "*/") {
                val op = s[i++]
                val l = left
                val r = atom()
                left = if (op == '*') { d -> l(d) * r(d) } else { d -> l(d) / r(d) }
            }
            return left
        }

        private fun atom(): (IntArray) -> Double {
            require(i < s.length) { "Formula ends too early" }
            val c = s[i]
            return when {
                c == '-' -> {
                    i++
                    val v = atom()
                    fun(d: IntArray): Double = -v(d)
                }
                c == '(' -> {
                    i++
                    val inner = sum()
                    require(i < s.length && s[i] == ')') { "Missing ')' in formula" }
                    i++
                    inner
                }
                c in 'A'..'Z' -> {
                    i++
                    require(i >= s.length || s[i] !in 'A'..'Z') { "Use single letters A-Z for bytes" }
                    val index = c - 'A'
                    fun(d: IntArray): Double = d[index].toDouble()
                }
                c.isDigit() || c == '.' -> {
                    val start = i
                    while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                    val n = requireNotNull(s.substring(start, i).toDoubleOrNull()) { "Bad number in formula" }
                    fun(_: IntArray): Double = n
                }
                else -> throw IllegalArgumentException("Unexpected '$c' in formula")
            }
        }
    }
}

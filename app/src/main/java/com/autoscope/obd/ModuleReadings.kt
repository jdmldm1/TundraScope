package com.autoscope.obd

/** One read request to a control unit outside the engine, and how to decode each sensor in its reply. */
class ModuleRequest(val module: VehicleModule, val request: String, private val decoders: Map<Sensor, (IntArray) -> Float>) {
    val sensors: Set<Sensor> get() = decoders.keys

    /** Null if the module didn't answer this request. NaN means it did, but has no reading yet. */
    fun decode(response: String): Map<Sensor, Float>? {
        val data = ObdDecoder.payload(response, "61" + request.drop(2)) ?: return null
        return try {
            decoders.mapValues { (_, decode) -> decode(data) }
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    companion object {
        private fun bit(byte: Int, position: Int) = { d: IntArray -> (d[byte] shr (7 - position) and 1).toFloat() }
        private fun mph(byte: Int) = { d: IntArray -> d[byte] * 1.28f * 0.621371f }
        private fun gForce(byte: Int) = { d: IntArray -> d[byte].toByte() / 50f }
        private fun steps(d: IntArray) = d[0].toFloat()
        /** 00 and FF mean the tire's sensor hasn't reported since the truck was switched on. */
        private fun tireTemp(byte: Int) = { d: IntArray -> if (d[byte] in 1..254) (d[byte] - 40) * 9f / 5f + 32f else Float.NaN }

        private val ABS = VehicleModule("ABS and stability control", "7B0")
        private val CLUSTER = VehicleModule("Instrument cluster", "7C0")
        private val CLIMATE = VehicleModule("Climate control", "7C4")
        private val TIRE_MONITOR = VehicleModule("Tire pressure", "750", "2A")

        /**
         * From the same recordings as [CustomPid.DEFAULTS]. All were recorded on 2021 Tundras except tire
         * temperature, which was only recorded up to 2019. A truck that never answers one just doesn't show it.
         */
        val ALL = listOf(
            // The right side comes first in this reply.
            ModuleRequest(ABS, "2103", mapOf(
                Sensor.WHEEL_FR to mph(0), Sensor.WHEEL_FL to mph(1), Sensor.WHEEL_RR to mph(2), Sensor.WHEEL_RL to mph(3)
            )),
            ModuleRequest(ABS, "2147", mapOf(
                Sensor.SIDE_G to gForce(0), Sensor.FORWARD_G to gForce(1), Sensor.YAW_RATE to { d -> d[2] - 128f },
                Sensor.STEERING to { d -> (d[3] * 256 + d[4]) / 10f - 3276.8f }
            )),
            ModuleRequest(ABS, "211F", mapOf(Sensor.BRAKE_PEDAL to bit(0, 0), Sensor.PARKING_BRAKE to bit(0, 1))),
            ModuleRequest(ABS, "213D", mapOf(Sensor.ABS_LIGHT to bit(0, 0), Sensor.BRAKE_LIGHT to bit(0, 1))),
            // One bit a wheel, so any of them counts.
            ModuleRequest(ABS, "215A", mapOf(
                Sensor.TRACTION_CONTROL to bit(0, 0), Sensor.STABILITY_CONTROL to { d -> if (d[1] and 0xF0 != 0) 1f else 0f }
            )),
            ModuleRequest(ABS, "215F", mapOf(Sensor.ABS_ACTIVE to { d -> if (d[0] and 0xF0 != 0) 1f else 0f })),

            ModuleRequest(CLUSTER, "2113", mapOf(Sensor.CLUSTER_VOLTS to { d -> d[0] / 10f })),
            ModuleRequest(CLUSTER, "2141", mapOf(Sensor.SINCE_OIL_CHANGE to { d -> d[0] * 100f })),

            ModuleRequest(CLIMATE, "214B", mapOf(Sensor.EVAPORATOR to { d -> (d[0] * 0.35f - 29.7f) * 9f / 5f + 32f })),
            ModuleRequest(CLIMATE, "213C", mapOf(Sensor.BLOWER to ::steps)),
            ModuleRequest(CLIMATE, "2144", mapOf(Sensor.AIR_INLET_DOOR to ::steps)),
            ModuleRequest(CLIMATE, "2141", mapOf(Sensor.AIR_MIX_DOOR to ::steps)),
            ModuleRequest(CLIMATE, "2143", mapOf(Sensor.AIR_OUTLET_DOOR to ::steps)),

            ModuleRequest(TIRE_MONITOR, "2116", mapOf(
                Sensor.TIRE_TEMP_FL to tireTemp(0), Sensor.TIRE_TEMP_FR to tireTemp(1),
                Sensor.TIRE_TEMP_RL to tireTemp(2), Sensor.TIRE_TEMP_RR to tireTemp(3)
            ))
        )
    }
}

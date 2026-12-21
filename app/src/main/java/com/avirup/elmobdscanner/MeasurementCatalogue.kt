package com.avirup.elmobdscanner

internal enum class Confidence(val code: String) {
    Standard("A"), VerifiedProprietary("B"), ValidatedCalculation("C"),
    Experimental("D"), Raw("E"), Unsupported("X");

    val displayable get() = this == Standard || this == VerifiedProprietary || this == ValidatedCalculation
}

internal enum class Origin { StandardOBD, Adapter, Manufacturer, Calculated }
internal enum class Priority { Critical, Fast, Normal, Slow, Snapshot }
internal enum class ValueType { Numeric, Status, Bytes }

internal data class Scale(val multiplier: Double = 1.0, val divisor: Double = 1.0,
                          val offset: Double = 0.0, val word: Boolean = false) {
    fun apply(raw: Int) = raw * multiplier / divisor + offset
    val formula get() = (if (word) "(256A+B)" else "A") +
        (if (multiplier == 1.0) "" else " × $multiplier") +
        (if (divisor == 1.0) "" else " / $divisor") +
        (if (offset == 0.0) "" else " + ($offset)")
    val range get() = apply(0)..apply(if (word) 65535 else 255)
}

// Stable IDs describe the meaning. Wire keys and legacy labels remain usable in old files.
internal data class Measurement(
    val id: String, val request: String, val label: String, val unit: String,
    val bytes: Int, val intervalMs: Int, val scale: Scale? = null,
    val displayName: String = label, val fields: Int = 1,
    val confidence: Confidence = Confidence.Standard,
    val origin: Origin = Origin.StandardOBD, val vehicles: String = "Generic",
    val version: Int = 1, val dependencies: Set<String> = setOf(request),
    val formula: String = scale?.formula ?: "Decode $request status",
    val expectedRange: ClosedFloatingPointRange<Double>? = scale?.range,
    val type: ValueType = if (unit.isEmpty()) ValueType.Status else ValueType.Numeric
) {
    val shortName get() = label
    val category get() = id.substringBefore('.')
    val priority get() = when (intervalMs) {
        0 -> Priority.Snapshot
        in 1..300 -> Priority.Critical
        in 301..1500 -> Priority.Fast
        in 1501..5000 -> Priority.Normal
        else -> Priority.Slow
    }
    fun decode(payload: String, source: String): List<Reading> {
        val pid = request.drop(2).toInt(16)
        val a = payload.take(2).toInt(16)
        val word = payload.take(4).toInt(16)
        fun sample(n: Double) = Reading(label, source, number(n), unit)
        val primary = scale?.let { sample(it.apply(if (it.word) word else a)) } ?: when (pid) {
            0x01 -> Reading(label, source, "MIL ${if (a >= 128) "on" else "off"} · ${a and 127} codes", "")
            0x03 -> Reading(label, source, when (a) {
                1 -> "Open loop · cold"
                2 -> "Closed loop"
                4 -> "Open loop · load or deceleration"
                8 -> "Open loop · fault"
                16 -> "Closed loop · fault"
                else -> "Status 0x${hex(a)}"
            }, "")
            0x13 -> Reading(label, source, oxygenSensors(a), "")
            0x1C -> Reading(label, source, compliance(a), "")
            else -> Reading(label, source, "", "", "unknown PID")
        }
        val extra = when (pid) {
            0x01 -> Reading("Readiness since clear", source, readiness(payload), "")
            0x14 -> {
                val b = word and 255
                if (b == 255) Reading("Oxygen B1S1 trim", source, "", "%", "Unavailable")
                else sample(measurements.getValue("0106").scale!!.apply(b)).copy(signal = "Oxygen B1S1 trim", unit = "%")
            }
            else -> null
        }
        return listOfNotNull(primary, extra)
    }
    val expiryMs get() = when (intervalMs) {
        0 -> Long.MAX_VALUE
        300 -> 2500L
        else -> maxOf(8000L, intervalMs * 2L + 5000)
    }
    fun period(visible: Boolean) = when {
        intervalMs == 0 -> 60000
        !visible -> intervalMs
        intervalMs == 300 -> 200
        intervalMs >= 15000 -> intervalMs
        else -> minOf(800, intervalMs)
    }
}

internal val measurements = listOf(
    Measurement("emissions.mil", "0101", "MIL / DTC count", "", 4, 30000, fields = 2),
    Measurement("fuel.status", "0103", "Fuel system", "", 2, 3000),
    Measurement("engine.load", "0104", "Load", "%", 1, 1200, Scale(100.0, 255.0), displayName = "Engine load"),
    Measurement("engine.coolant", "0105", "Coolant", "°C", 1, 4000, Scale(offset = -40.0), displayName = "Coolant temperature"),
    Measurement("fuel.stft1", "0106", "STFT", "%", 1, 3000, Scale(100.0, 128.0, -100.0), displayName = "Short-term fuel trim"),
    Measurement("fuel.ltft1", "0107", "LTFT", "%", 1, 10000, Scale(100.0, 128.0, -100.0), displayName = "Long-term fuel trim"),
    Measurement("fuel.pressure", "010A", "Fuel pressure", "kPa", 1, 10000, Scale(3.0)),
    Measurement("intake.map", "010B", "MAP", "kPa", 1, 300, Scale(), displayName = "Manifold absolute pressure"),
    Measurement("engine.rpm", "010C", "RPM", "rpm", 2, 300, Scale(divisor = 4.0, word = true), displayName = "Engine speed"),
    Measurement("vehicle.speed", "010D", "Speed", "km/h", 1, 300, Scale(), displayName = "Vehicle speed"),
    Measurement("ignition.advance", "010E", "Timing", "°", 1, 1200, Scale(1.0, 2.0, -64.0), displayName = "Ignition advance"),
    Measurement("intake.temperature", "010F", "Intake temperature", "°C", 1, 5000, Scale(offset = -40.0), displayName = "Intake air temperature"),
    Measurement("intake.maf", "0110", "MAF", "g/s", 2, 1200, Scale(divisor = 100.0, word = true), displayName = "Mass air flow"),
    Measurement("intake.throttle", "0111", "Throttle", "%", 1, 1200, Scale(100.0, 255.0), displayName = "Throttle position"),
    Measurement("emissions.oxygenSensors", "0113", "Oxygen sensors present", "", 1, 0),
    Measurement("emissions.oxygen1", "0114", "Oxygen B1S1", "V", 2, 3000, Scale(divisor = 200.0), fields = 2),
    Measurement("emissions.compliance", "011C", "OBD compliance", "", 1, 0),
    Measurement("engine.runtime", "011F", "Runtime", "s", 2, 30000, Scale(word = true)),
    Measurement("emissions.milDistance", "0121", "Distance with MIL on", "km", 2, 10000, Scale(word = true)),
    Measurement("emissions.purge", "012E", "Commanded EVAP purge", "%", 1, 15000, Scale(100.0, 255.0)),
    Measurement("fuel.level", "012F", "Tank level", "%", 1, 30000, Scale(100.0, 255.0)),
    Measurement("emissions.warmups", "0130", "Warm-ups", "cycles", 1, 0, Scale()),
    Measurement("emissions.clearDistance", "0131", "Distance since clear", "km", 2, 10000, Scale(word = true)),
    Measurement("environment.barometer", "0133", "Barometer", "kPa", 1, 60000, Scale()),
    Measurement("electrical.ecuVoltage", "0142", "ECU voltage", "V", 2, 4000, Scale(divisor = 1000.0, word = true)),
    Measurement("engine.absoluteLoad", "0143", "Absolute load", "%", 2, 10000, Scale(100.0, 255.0, word = true)),
    Measurement("fuel.equivalence", "0144", "Equivalence ratio", "ratio", 2, 10000, Scale(divisor = 32768.0, word = true)),
    Measurement("intake.relativeThrottle", "0145", "Relative throttle", "%", 1, 10000, Scale(100.0, 255.0)),
    Measurement("driver.pedalD", "0149", "Pedal D", "%", 1, 1200, Scale(100.0, 255.0)),
    Measurement("fuel.type", "0151", "Fuel type", "fuel type code", 1, 0, Scale()),
    Measurement("fuel.ethanol", "0152", "Ethanol", "%", 1, 60000, Scale(100.0, 255.0)),
    Measurement("engine.oilTemperature", "015C", "Oil temperature", "°C", 1, 10000, Scale(offset = -40.0)),
    Measurement("fuel.rate", "015E", "Fuel rate", "L/h", 2, 1200, Scale(divisor = 20.0, word = true)),
    Measurement("electrical.adapterVoltage", "ATRV", "Adapter voltage", "V", 0, 30000, origin = Origin.Adapter, formula = "ELM voltage in volts", expectedRange = 0.0..99.99),
).associateBy { it.request }
internal val names = measurements.filterKeys { it.startsWith("01") }
    .mapKeys { it.key.drop(2).toInt(16) }.mapValues { it.value.label }
internal val snapshotCommands = measurements.filterValues { it.intervalMs == 0 }.keys
internal fun displaySignals(commands: List<String>) = commands
    .filter { measurements[it]?.confidence?.displayable == true }
    .sortedBy { measurements.getValue(it).period(false) }
    .flatMap { id -> List(measurements.getValue(id).fields) { if (it == 0) id else "$id.$it" } }


// Old exports used the same wire key for both oxygen fields and sometimes
// recorded the trim with the voltage unit. Resolve the field before its unit.
internal fun recordedDefinition(command: String, label: String): Measurement? {
    val secondary = outputs["$command.1"]
    return if (secondary?.label == label) secondary else outputs[command]
}

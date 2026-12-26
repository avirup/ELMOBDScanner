package com.avirup.elmobdscanner

/*
 * The list of standard readings the app understands, one line for each, such as engine speed.
 *
 *   Measurement   what is known about one reading: name, unit, size, formula, how often to ask
 *   Scale         the formula, as numbers
 *   measurements  the list itself, looked up by request, such as "010C"
 *
 * These come from the public OBD-II standard and are the same in every car that supports them. The
 * one exception is ATRV, the battery voltage, which the adapter measures by itself.
 * Readings that belong to one model of car are kept in vehicle files, never here. Values the app
 * works out by itself, such as distance, are in Definitions.kt.
 */

/**
 * How far a reading can be trusted, from A (a standard reading) to E (bytes with no known meaning)
 * and X (unusable). Only A, B and C may appear on the dashboard and Live data.
 */
internal enum class Confidence(val code: String) {
    Standard("A"), VerifiedProprietary("B"), ValidatedCalculation("C"),
    Experimental("D"), Raw("E"), Unsupported("X");

    val displayable get() = this == Standard || this == VerifiedProprietary || this == ValidatedCalculation
}

// Origin and Priority describe a reading, but no other code acts on them yet.
internal enum class Origin { StandardOBD, Adapter, Manufacturer, Calculated }
internal enum class Priority { Critical, Fast, Normal, Slow, Snapshot }
// A number such as 1726, words such as "Closed loop", or bytes nobody has decoded.
internal enum class ValueType { Numeric, Status, Bytes }

/**
 * A formula that turns the car's number into a real one: multiply, divide, then add the offset.
 *
 * Keeping the formula as four numbers, not as code, means one line in the list below is enough to
 * add a reading. The names A and B come from the OBD standard: A is the first byte, B the second.
 * With [word] set the value fills two bytes and is 256 × A + B. Otherwise it is A alone.
 */
internal data class Scale(val multiplier: Double = 1.0, val divisor: Double = 1.0,
                          val offset: Double = 0.0, val word: Boolean = false) {
    // Example: coolant arrives as 123. The formula adds -40, giving 83 °C. The car sends every
    // temperature 40 too high because a byte cannot be negative.
    fun apply(raw: Int) = raw * multiplier / divisor + offset
    // The same formula as text for people to read, leaving out parts that change nothing.
    val formula get() = (if (word) "(256A+B)" else "A") +
        (if (multiplier == 1.0) "" else " × $multiplier") +
        (if (divisor == 1.0) "" else " / $divisor") +
        (if (offset == 0.0) "" else " + ($offset)")
    // The lowest and highest results possible, from all bits off to all bits on.
    val range get() = apply(0)..apply(if (word) 65535 else 255)
}

/**
 * Everything the app knows about one reading. Most parts have a default, so a line in the list
 * below only mentions what is special about that reading.
 *
 * Trip files store [request] and [label], so changing either would make older trips harder to
 * read. [id] is a permanent name that describes the meaning.
 */
internal data class Measurement(
    val id: String, val request: String, val label: String, val unit: String,
    // bytes: the size of the value in the reply. Needed to split grouped replies.
    // intervalMs: how often to ask when it is not on screen. 0 means ask once, as it never changes.
    // scale: the formula, or null for readings that are words and are handled in decode().
    val bytes: Int, val intervalMs: Int, val scale: Scale? = null,
    // fields: how many readings one reply gives. Usually 1, but 0101 and 0114 give 2.
    val displayName: String = label, val fields: Int = 1,
    // The rest describe the reading. Nothing reads origin, vehicles or expectedRange yet.
    // dependencies: the requests it needs. For a standard reading that is only its own request.
    val confidence: Confidence = Confidence.Standard,
    val origin: Origin = Origin.StandardOBD, val vehicles: String = "Generic",
    val version: Int = 1, val dependencies: Set<String> = setOf(request),
    val formula: String = scale?.formula ?: "Decode $request status",
    val expectedRange: ClosedFloatingPointRange<Double>? = scale?.range,
    val type: ValueType = if (unit.isEmpty()) ValueType.Status else ValueType.Numeric
) {
    val shortName get() = label
    val category get() = id.substringBefore('.')
    // Another way of describing intervalMs. "get()" works the answer out each time it is asked for.
    val priority get() = when (intervalMs) {
        0 -> Priority.Snapshot
        in 1..300 -> Priority.Critical
        in 301..1500 -> Priority.Fast
        in 1501..5000 -> Priority.Normal
        else -> Priority.Slow
    }

    /**
     * Turns the value part of a reply into readings. [payload] is only the value, for example
     * "1AF8", because readings() in Telemetry.kt has already checked and removed the rest.
     */
    fun decode(payload: String, source: String): List<Reading> {
        val pid = request.drop(2).toInt(16)
        // The first byte, and the first two bytes joined. Two hexadecimal digits make one byte.
        val a = payload.take(2).toInt(16)
        val word = payload.take(4).toInt(16)
        // A small function that exists only inside this one, to avoid repeating the same details.
        fun sample(n: Double) = Reading(label, source, number(n), unit)
        // With a scale, use the formula. Without one, the byte is a code that stands for words.
        val primary = scale?.let { sample(it.apply(if (it.word) word else a)) } ?: when (pid) {
            // One byte holds two facts. The highest bit, worth 128, is the engine warning light (MIL).
            // The other seven count the fault codes. So 131 means light on, 3 codes.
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
        // Two readings carry a second value in the same reply.
        val extra = when (pid) {
            0x01 -> Reading("Readiness since clear", source, readiness(payload), "")
            0x14 -> {
                val b = word and 255
                // The standard says 255 here means "this sensor is not used for trim".
                if (b == 255) Reading("Oxygen B1S1 trim", source, "", "%", "Unavailable")
                else sample(measurements.getValue("0106").scale!!.apply(b)).copy(signal = "Oxygen B1S1 trim", unit = "%")
            }
            else -> null
        }
        return listOfNotNull(primary, extra)
    }

    /**
     * How long a value stays believable. After this many milliseconds without a new one, the app
     * stops showing it as current. Long.MAX_VALUE is so large that it means "never expires".
     */
    val expiryMs get() = when (intervalMs) {
        0 -> Long.MAX_VALUE
        300 -> 2500L
        else -> maxOf(8000L, intervalMs * 2L + 5000)
    }

    /**
     * How often to ask, in milliseconds. A reading that is on screen is asked for more often: every
     * 200 ms for the fastest, and at least every 800 ms for the rest. Readings that hardly change
     * (15 seconds or more) keep their own pace, because asking faster would tell us nothing new.
     */
    fun period(visible: Boolean) = when {
        intervalMs == 0 -> 60000
        !visible -> intervalMs
        intervalMs == 300 -> 200
        intervalMs >= 15000 -> intervalMs
        else -> minOf(800, intervalMs)
    }
}

/**
 * The list. Each line gives: id, request, label, unit, bytes, how often to ask, then the formula.
 *
 * For example, engine speed: ask with 010C, two bytes, every 300 ms, 256A+B divided by 4.
 */
internal val measurements = listOf(
    Measurement("emissions.mil", "0101", "MIL / DTC count", "", 4, 30000, fields = 2),
    Measurement("fuel.status", "0103", "Fuel system", "", 2, 3000),
    Measurement("engine.load", "0104", "Load", "%", 1, 1000, Scale(100.0, 255.0), displayName = "Engine load"),
    Measurement("engine.coolant", "0105", "Coolant", "°C", 1, 4000, Scale(offset = -40.0), displayName = "Coolant temperature"),
    Measurement("fuel.stft1", "0106", "STFT", "%", 1, 3000, Scale(100.0, 128.0, -100.0), displayName = "Short-term fuel trim"),
    Measurement("fuel.ltft1", "0107", "LTFT", "%", 1, 10000, Scale(100.0, 128.0, -100.0), displayName = "Long-term fuel trim"),
    Measurement("fuel.pressure", "010A", "Fuel pressure", "kPa", 1, 10000, Scale(3.0)),
    Measurement("intake.map", "010B", "MAP", "kPa", 1, 300, Scale(), displayName = "Manifold absolute pressure"),
    Measurement("engine.rpm", "010C", "RPM", "rpm", 2, 300, Scale(divisor = 4.0, word = true), displayName = "Engine speed"),
    Measurement("vehicle.speed", "010D", "Speed", "km/h", 1, 300, Scale(), displayName = "Vehicle speed"),
    Measurement("ignition.advance", "010E", "Timing", "°", 1, 1000, Scale(1.0, 2.0, -64.0), displayName = "Ignition advance"),
    Measurement("intake.temperature", "010F", "Intake temperature", "°C", 1, 5000, Scale(offset = -40.0), displayName = "Intake air temperature"),
    Measurement("intake.maf", "0110", "MAF", "g/s", 2, 1200, Scale(divisor = 100.0, word = true), displayName = "Mass air flow"),
    Measurement("intake.throttle", "0111", "Throttle", "%", 1, 1000, Scale(100.0, 255.0), displayName = "Throttle position"),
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
).associateBy { it.request }  // Turns the list into a map, so measurements["010C"] finds a line.

// The same names looked up by PID number: names[12] is "RPM", because 0C is 12.
internal val names = measurements.filterKeys { it.startsWith("01") }
    .mapKeys { it.key.drop(2).toInt(16) }.mapValues { it.value.label }

// Readings that never change while connected, such as fuel type. Asked for once.
internal val snapshotCommands = measurements.filterValues { it.intervalMs == 0 }.keys

/**
 * The readings that Live data can show for these commands, fastest first. A reply with a second
 * value gets a second entry: 0114 gives "0114" and "0114.1".
 */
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

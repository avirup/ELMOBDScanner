package com.avirup.elmobdscanner

/*
 * Turns three replies that are codes, not measurements, into words:
 *
 *   readiness()      which of the car's self-tests have finished (from 0101)
 *   oxygenSensors()  which oxygen sensors are fitted (from 0113)
 *   compliance()     which emissions rules the car was built to (from 011C)
 *
 * They run each time one of those replies is decoded, during live preview, a trip or a test.
 * Measurement.decode() calls all three. standardPid() in Extended.kt also uses readiness(), for a
 * similar reply that covers the current drive only.
 *
 * The first two pack several yes/no answers into one byte. A byte is eight bits, each 0 or 1, so it
 * can answer eight questions. Bits are counted from the right, starting at 0. For example, 65 in
 * hexadecimal is 0110 0101 in bits, so the answers to questions 0, 2, 5 and 6 are "yes".
 */

/**
 * Is this bit 1? "1 shl bit" makes a number with only that bit set: 1, 2, 4, 8 and so on. "and"
 * keeps only the bits that are 1 in both numbers, so the result is 0 unless ours was set too.
 */
private fun Int.has(bit: Int) = this and (1 shl bit) != 0

/**
 * Describes the car's self-tests, called monitors. After fault codes are cleared or the battery is
 * disconnected they all start again, and each finishes when the car has been driven in the right
 * way. So "incomplete" means not tested yet. It does not mean something is broken.
 *
 * [payload] is four bytes, A to D. A holds the warning light and code count, which decode() in
 * MeasurementCatalogue.kt handles. ScanReport.kt reads the text made here back again, so keep the
 * "name: state" form and the " · " between them.
 */
internal fun readiness(payload: String): String {
    // Cut the text into pairs of digits and give each byte a name. The _ means "not needed".
    val (_, b, c, d) = payload.chunked(2).map { it.toInt(16) }
    // Bit 3 of B says which kind of engine this is. Compression ignition means diesel. Spark ignition
    // means petrol, and the two have different tests. "null" marks a position with no test.
    val compression = b.has(3)
    val monitors = if (compression) listOf(
        "NMHC catalyst", "NOx/SCR", null, "Boost", null, "Exhaust sensor", "PM filter", "EGR/VVT"
    ) else listOf(
        "Catalyst", "Heated catalyst", "Evaporative system", "Secondary air",
        "A/C refrigerant", "Oxygen sensor", "Oxygen heater", "EGR/VVT"
    )
    val states = mutableListOf(if (compression) "Compression ignition" else "Spark ignition")
    // Each test needs two answers: does this car have it, and is it still unfinished?
    fun monitor(name: String, supported: Boolean, incomplete: Boolean) {
        val state = when {
            !supported -> "unsupported"
            incomplete -> "incomplete"
            else -> "complete"
        }
        states += "$name: $state"
    }
    // Every engine has these three. Bits 0 to 2 of B say "has it", bits 4 to 6 say "unfinished".
    listOf("Misfire", "Fuel system", "Components").forEachIndexed { i, name ->
        monitor(name, b.has(i), b.has(i + 4))
    }
    // The other tests use a whole byte for each answer: C says "has it", D says "unfinished".
    monitors.forEachIndexed { i, name -> if (name != null) monitor(name, c.has(i), d.has(i)) }
    return states.joinToString(" · ")
}

/**
 * Lists the oxygen sensors fitted. B is the bank, or side of the engine, and S counts from the engine
 * towards the tailpipe. Bits 0 to 3 are bank 1 and bits 4 to 7 are bank 2, so bit 5 is B2S2.
 */
internal fun oxygenSensors(bits: Int) = (0..7).filter { bits.has(it) }
    .joinToString(", ") { "B${it / 4 + 1}S${it % 4 + 1}" }.ifEmpty { "None reported" }

/**
 * Names the emissions rules the car was built to. Here the whole byte is one code, so this is just a
 * list to look it up in. The code itself is added in brackets, so an unknown one can still be found.
 */
internal fun compliance(code: Int): String {
    val standard = when (code) {
        1 -> "OBD II (CARB)"
        2 -> "OBD (EPA)"
        3 -> "OBD and OBD II"
        4 -> "OBD I"
        5 -> "Non-OBD"
        6 -> "EOBD"
        7 -> "EOBD and OBD II"
        8 -> "EOBD and OBD"
        9 -> "EOBD, OBD and OBD II"
        10 -> "JOBD"
        11 -> "JOBD and OBD II"
        12 -> "JOBD and EOBD"
        13 -> "JOBD, EOBD and OBD II"
        17 -> "EMD"
        18 -> "EMD+"
        19 -> "HD OBD-C"
        20 -> "HD OBD"
        21 -> "WWH-OBD"
        23 -> "HD EOBD-I"
        24 -> "HD EOBD-I N"
        25 -> "HD EOBD-II"
        26 -> "HD EOBD-II N"
        28 -> "OBDBr-1"
        29 -> "OBDBr-2"
        30 -> "KOBD"
        31 -> "IOBD I"
        32 -> "IOBD II"
        33 -> "HD EOBD-IV"
        else -> "Unknown standard"
    }
    return "$standard (0x${hex(code)})"
}

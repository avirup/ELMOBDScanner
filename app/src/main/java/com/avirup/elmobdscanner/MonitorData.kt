package com.avirup.elmobdscanner

private fun Int.has(bit: Int) = this and (1 shl bit) != 0

internal fun readiness(payload: String): String {
    val (_, b, c, d) = payload.chunked(2).map { it.toInt(16) }
    val compression = b.has(3)
    val monitors = if (compression) listOf(
        "NMHC catalyst", "NOx/SCR", null, "Boost", null, "Exhaust sensor", "PM filter", "EGR/VVT"
    ) else listOf(
        "Catalyst", "Heated catalyst", "Evaporative system", "Secondary air",
        "A/C refrigerant", "Oxygen sensor", "Oxygen heater", "EGR/VVT"
    )
    val states = mutableListOf(if (compression) "Compression ignition" else "Spark ignition")
    fun monitor(name: String, supported: Boolean, incomplete: Boolean) {
        val state = when {
            !supported -> "unsupported"
            incomplete -> "incomplete"
            else -> "complete"
        }
        states += "$name: $state"
    }
    listOf("Misfire", "Fuel system", "Components").forEachIndexed { i, name ->
        monitor(name, b.has(i), b.has(i + 4))
    }
    monitors.forEachIndexed { i, name -> if (name != null) monitor(name, c.has(i), d.has(i)) }
    return states.joinToString(" · ")
}

internal fun oxygenSensors(bits: Int) = (0..7).filter { bits.has(it) }
    .joinToString(", ") { "B${it / 4 + 1}S${it % 4 + 1}" }.ifEmpty { "None reported" }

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

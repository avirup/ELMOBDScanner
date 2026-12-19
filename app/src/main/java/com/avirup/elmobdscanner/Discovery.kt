package com.avirup.elmobdscanner

import java.util.Locale

internal fun hex(value: Int) = "%02X".format(Locale.US, value)

internal const val CAN_6 = "ISO 15765-4 CAN · 11-bit · 500 kbit/s"

// Reference only. Always poll from the connected ECU's fresh support map.
private val eonReference = mapOf(0x00 to 0xBC3EB013L, 0x20 to 0x8005A001L, 0x40 to 0x68000000L)

internal val names = mapOf(
    0x13 to "Oxygen sensors present", 0x1C to "OBD compliance",
    0x21 to "Distance with MIL on", 0x2E to "Commanded EVAP purge",
    0x01 to "MIL / DTC count", 0x03 to "Fuel system", 0x04 to "Load",
    0x05 to "Coolant", 0x06 to "STFT", 0x07 to "LTFT", 0x0A to "Fuel pressure",
    0x0B to "MAP", 0x0C to "RPM", 0x0D to "Speed", 0x0E to "Timing",
    0x0F to "Intake temperature", 0x10 to "MAF", 0x11 to "Throttle",
    0x14 to "Oxygen B1S1", 0x1F to "Runtime", 0x2F to "Tank level",
    0x30 to "Warm-ups", 0x31 to "Distance since clear", 0x33 to "Barometer",
    0x42 to "ECU voltage", 0x43 to "Absolute load", 0x44 to "Equivalence ratio",
    0x45 to "Relative throttle", 0x49 to "Pedal D", 0x51 to "Fuel type",
    0x52 to "Ethanol", 0x5C to "Oil temperature", 0x5E to "Fuel rate"
)

private data class Bitmap(val source: String?, val bits: Long)

// Headerless, 11/29-bit CAN with a single-frame length, or three-byte K-line/J1850
// headers with optional checksum. Never search arbitrary payloads for a 41 marker.
internal data class Frame(val source: String?, val payload: String)

internal fun frame(line: String, pid: Int, bytes: Int): Frame? {
    val data = line.uppercase().filterNot { it.isWhitespace() }.removePrefix("SEARCHING...")
    if (!data.matches(Regex("[A-F0-9]+"))) return null
    val length = 4 + 2 * bytes
    val offset = when (data.length - length) {
        0 -> 0
        5 -> 5
        6, 8 -> 6
        10 -> 10
        else -> return null
    }
    if (!data.startsWith("41" + hex(pid), offset)) return null
    val source = when (offset) {
        0 -> null
        6 -> data.substring(4, 6)
        else -> {
            if (data.substring(offset - 2, offset) != hex(bytes + 2)) return null
            data.take(offset - 2)
        }
    }
    return Frame(source, data.substring(offset + 4, offset + length))
}

private fun decode(line: String, base: Int) = frame(line, base, 4)?.let {
    Bitmap(it.source, it.payload.toLong(16))
}

internal fun discover(advertised: MutableSet<Int>, ask: (String) -> String): String {
    fun value(command: String) = ask(command).lines().map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.equals(command, true) && it != "?" } ?: "Unknown"

    listOf("ATZ", "ATI", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { ask(it) }
    val initial = ask("0100").lines().mapNotNull { decode(it, 0) }
    val protocol = value("ATDP")
    val number = value("ATDPN")
    val voltage = value("ATRV")
    val description = when (number.uppercase()) {
        "6", "A6" -> CAN_6
        else -> protocol
    }
    val header = "Protocol: $description ($number)\nAdapter: $voltage"
    val headed = if (value("ATH1").equals("OK", true)) {
        ask("0100").lines().mapNotNull { decode(it, 0) }
    } else emptyList()
    var maps = headed
    if (maps.isEmpty()) {
        ask("ATH0")
        maps = initial
    }
    if (maps.isEmpty()) return "$header\n\nNo valid 0100 reply. Check ignition and review raw replies."

    val results = mutableListOf<String>()
    val observed = mutableMapOf<Int, Long>()
    var base = 0
    while (true) {
        val next = mutableSetOf<String?>()
        for ((index, map) in maps.withIndex()) {
            val (source, bits) = map
            if (source == "7E8") observed[base] = bits
            val pids = (1..31).filter { bits and (1L shl (32 - it)) != 0L }
                .map { base + it }
            advertised.addAll(pids)
            val label = source?.let { "ECU $it" } ?: "Source unknown · reply ${index + 1}"
            results += "$label · 01${hex(base)} · ${pids.size} advertised\n" +
                pids.joinToString("   ") { "01" + hex(it) + (names[it]?.let { n -> " $n" } ?: "") }
            if (bits and 1L != 0L) next += source
        }
        if (next.isEmpty() || base == 0xE0) break
        base += 32
        val command = "01" + hex(base)
        maps = ask(command).lines().mapNotNull { decode(it, base) }
            .filter { it.source in next || null in next }
        for (source in next) {
            if (maps.none { it.source == source }) {
                results += "$command unresolved · ${source ?: "unknown source"}"
            }
        }
        if (maps.isEmpty()) break
    }
    val comparison = if (description == CAN_6 && observed == eonReference)
        "\n7E8 matches Eon reference · 23 advertised PIDs" else ""
    return header + comparison + "\n\n" + results.joinToString("\n\n")
}

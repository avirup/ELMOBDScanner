package com.avirup.elmobdscanner

// ELM automatic formatting with 11-bit or 29-bit ISO 15765 response IDs.
// Incomplete ISO-TP messages are retained in the raw log, never decoded as empty DTCs.
internal fun payloads(raw: String, service: String): List<Pair<String, String>> {
    class Pending(val length: Int, var data: String, var sequence: Int = 1)
    val pending = mutableMapOf<String, Pending>()
    val complete = mutableListOf<Pair<String, String>>()
    for (line in raw.lines()) {
        val s = line.uppercase().filterNot { it.isWhitespace() }
        if (s.length < 4 || !s.matches(Regex("[0-9A-F]+"))) continue
        val wide = s.startsWith("18DAF1") && s.length % 2 == 0
        if (!wide && s.length % 2 == 0) {
            if (s.startsWith(service)) complete.add("Unknown" to s)
            continue
        }
        val offset = if (wide) 8 else 3
        if (s.length !in offset+4..offset+16) continue
        val source = s.take(offset)
        val pci = s.substring(offset, offset + 2).toInt(16)
        val data = s.drop(offset + 2)
        when (pci shr 4) {
            0 -> if (pci in 1..7 && data.length >= 2 * pci)
                complete.add(source to data.take(2 * pci))
            1 -> {
                pending.remove(source)
                val length = s.substring(offset+1, offset+4).toInt(16)
                if (data.length == 14 && length >= 8) pending[source] = Pending(length * 2, data.drop(2))
            }
            2 -> {
                val part = pending[source] ?: continue
                if ((pci and 15) != part.sequence) {
                    pending.remove(source)
                    continue
                }
                part.data += data
                part.sequence = (part.sequence + 1) % 16
                if (part.data.length >= part.length) {
                    complete.add(source to part.data.take(part.length))
                    pending.remove(source)
                }
            }
        }
    }
    return complete.filter { it.second.startsWith(service) }
}

internal fun dtc(pair: String): String {
    val nibble = pair.first().digitToInt(16)
    return "${"PCBU"[nibble / 4]}${nibble % 4}${pair.drop(1)}"
}

private fun describe(command: String, body: String): String? {
    val data = body.drop(command.length)
    if (command in listOf("03", "07", "0A")) {
        if (data.length < 2) return null
        val count = data.take(2).toInt(16)
        if (data.length != 2 + 4 * count) return null
        return data.drop(2).take(4 * count).chunked(4).joinToString { dtc(it) }.ifEmpty { "0 codes" }
    }
    if (data.isEmpty()) return null
    if (command.startsWith("02")) {
        val pid = command.substring(2, 4)
        if (pid == "02" && data.length == 4) return if (data == "0000") "No freeze DTC" else dtc(data)
        if (pid.toInt(16) in names) {
            val values = readings("01$pid", "41$pid$data").filter { it.quality == "valid" }
            if (values.isNotEmpty()) return values.joinToString { "${it.signal} ${it.value} ${it.unit}" }
        }
    }
    if (command.startsWith("06") && !command.endsWith("00") && (data.length + 2) % 18 == 0) {
        return body.drop(2).chunked(18).joinToString { record ->
            "MID ${record.take(2)} TID ${record.substring(2,4)} scale ${record.substring(4,6)}" +
                " raw value/min/max ${record.drop(6).chunked(4).joinToString("/")}"
        }
    }
    if (command in listOf("0902", "0904", "090A")) {
        val ascii = data.drop(2).chunked(2).map { it.toInt(16).toChar() }
            .filter { it.code in 32..126 }.joinToString("").trim()
        if (ascii.isNotEmpty()) return ascii
    }
    if (command == "0906") return "CVN " + data.drop(2).chunked(8).joinToString()
    if (command == "0908") return "Tracking counters " + data.drop(2).chunked(4).joinToString { it.toInt(16).toString() }
    return "Hex $data"
}

internal fun diagnosticReadings(command: String, raw: String): List<Reading> {
    val label = when (command) {
        "03" -> "Stored DTCs"
        "07" -> "Pending DTCs"
        "0A" -> "Permanent DTCs"
        "0902" -> "VIN"
        "0904" -> "Calibration ID"
        "0906" -> "Calibration verification"
        "0908" -> "In-use performance"
        "090A" -> "ECU name"
        else -> when (command.take(2)) {
            "02" -> "Freeze frame 0"
            "06" -> "Monitor results"
            "09" -> "Vehicle information"
            else -> "Adapter $command"
        }
    }
    if (command.startsWith("AT")) {
        val value = raw.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.equals(command,true) }.joinToString()
        if (value.isNotBlank() && value !in listOf("?", "ERROR", "NO DATA"))
            return listOf(Reading(label, "Adapter", value, ""))
    } else {
        val positive = hex(command.take(2).toInt(16) + 64) + command.drop(2)
        val values = payloads(raw, positive).mapNotNull { (source, body) ->
            describe(command, body)?.let { Reading(label, source, it, "") }
        }
        if (values.isNotEmpty()) return values
    }
    return listOf(Reading(label, "Unknown", "", "", "Unavailable or incomplete"))
}

internal fun snapshot(before: Boolean, stopped: () -> Boolean, ask: (String) -> String) {
    val adapter = if (before) listOf("ATI", "AT@1", "ATDP", "ATDPN") else emptyList()
    for (command in adapter + listOf("ATIGN", "ATCS", "ATRV", "03", "07", "0A")) {
        if (stopped()) return
        ask(command)
    }
    // Read frame zero and supported monitor IDs. Follow continuation bits only.
    for (mode in if (before) listOf("09", "02", "06") else listOf("02", "06")) {
        val suffix = if (mode == "02") "00" else ""
        for (base in 0..224 step 32) {
            if (stopped()) return
            val query = mode + hex(base) + suffix
            val prefix = hex(mode.toInt(16) + 64) + hex(base) + suffix
            val masks = payloads(ask(query), prefix).mapNotNull {
                it.second.drop(prefix.length).takeIf { bits -> bits.length == 8 }?.toLong(16)
            }
            val mask = masks.fold(0L) { acc, bits -> acc or bits }
            for (index in 1..31) {
                if (stopped()) return
                val id = base + index
                val supported = mask and (1L shl (32 - index)) != 0L
                val wanted = when (mode) {
                    "02" -> if (id == 2) true else supported && id in names
                    "09" -> id in listOf(2,4,6,8,10) && (supported || masks.isEmpty())
                    else -> supported
                }
                if (wanted) ask(mode + hex(id) + suffix)
            }
            if (mask and 1L == 0L) break
        }
    }
}

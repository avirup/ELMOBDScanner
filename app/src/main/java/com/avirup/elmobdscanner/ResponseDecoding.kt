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
            0 -> singleFrameBody(s.drop(offset))?.let { complete.add(source to it) }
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

@JvmOverloads internal fun diagnosticReadings(command: String, raw: String, protocol: String? = null): List<Reading> {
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
        if (command in setOf("03","07","0A") && protocol !in setOf("6","7","8","9")) {
            legacyCodes(raw,positive,label)?.let { return it }
            if (protocol in setOf("1","2","3","4","5"))
                return listOf(Reading(label,"Unknown","","","Unavailable or incomplete"))
        }
        val older = protocol?.let { serialMessages(it,raw) }?.groupBy({ it.first },{ it.second })?.flatMap { (source,bodies) ->
            val joined = if (command.startsWith("09")) joinNumbered(bodies,positive) else null
            (joined?.let { listOf(positive + "01" + it) } ?: bodies).map { source to it }
        }?.filter { it.second.startsWith(positive) }
        val values = (older ?: payloads(raw, positive)).mapNotNull { (source, body) ->
            describe(command, body)?.let { Reading(label, source, it, "") }
        }
        if (values.isNotEmpty()) return values
    }
    return listOf(Reading(label, "Unknown", "", "", "Unavailable or incomplete"))
}

internal val blockSizes = mapOf("2101" to 38,"2102" to 38,"2103" to 8,"2104" to 8,"2105" to 5,
    "2110" to 25,"2111" to 27,"2112" to 25,"2113" to 56,"2114" to 13)

internal fun labDecode(cmd: String, raw: String, expected: String?) = decodeCan(cmd,raw,expected,false)

internal fun decodeCan(cmd: String, raw: String, expected: String?, extras: Boolean): List<Reading> {
    if (cmd.startsWith("AT")) return diagnosticReadings(cmd,raw)
    fun bad(reason: String) = listOf(Reading(cmd,"Unknown","","",reason))
    val error = raw.trim().uppercase()
    if (error in listOf("NO DATA","?","STOPPED","CAN ERROR","BUS ERROR","ERROR","UNABLE TO CONNECT"))
        return bad(error)
    val (id,body) = labMessage(raw) ?: return bad("Malformed or multiple replies")
    if (expected != null && expected != id) return bad("Wrong ECU")
    if (body.startsWith("7F")) return bad("Negative reply")
    if (cmd == "0904") return diagnosticReadings(cmd,raw)
    if (cmd == "0100") return if (body.startsWith("4100") && body.length == 12)
        listOf(Reading("PID support",id,body.drop(4),"")) else bad("Invalid bitmap")
    if (cmd in blockSizes) {
        if (id != "7E8" || !body.startsWith("61"+cmd.drop(2)) || body.length != 4+2*blockSizes.getValue(cmd))
            return bad("Invalid block")
        val value = body.drop(4)
        return listOf(Reading("Payload",id,value,"hex",if (value.isFiller()) "Blank block" else "unscaled"))
    }
    if (!cmd.startsWith("01") || !body.startsWith("41")) return bad("Unexpected service")
    val pids = cmd.drop(2).take((cmd.length-2)/2*2).chunked(2)
    var rest = body.drop(2)
    val decoded = mutableListOf<Reading>()
    for (pid in pids) {
        val width = measurements["01$pid"]?.bytes ?: return bad("Unsupported PID")
        if (!rest.startsWith(pid) || rest.length < 2+width*2) return bad("Incomplete or reordered PIDs")
        val fields = readings("01$pid","41"+rest.take(2+width*2))
        val item = fields.firstOrNull()
        if (item?.quality != "valid") return bad("Unsupported PID")
        decoded.add(item.copy(source=id))
        if (extras) decoded.addAll(fields.drop(1).map { it.copy(source=id) })
        rest = rest.drop(2+width*2)
    }
    return if (rest.isEmpty() && decoded.isNotEmpty()) decoded else bad("Unexpected payload")
}

// Pre-CAN OBD uses three two-byte slots, with trailing 0000 padding, no count.
// Headers on: ISO 9141/J1850 VPW, J1850 PWM or ISO 14230 length + tester.
// ELM may strip the checksum. Never interpret a short counted CAN body as slots.
private fun legacyCodes(raw: String, service: String, label: String): List<Reading>? {
    val lines = raw.lines().map { it.uppercase().filterNot(Char::isWhitespace) }.filter(String::isNotEmpty)
    val codes = linkedMapOf<String,MutableList<String>>()
    for (line in lines) {
        if (!line.matches(Regex("[0-9A-F]+"))) return null
        val offset = when {
            line.length == 14 -> 0
            line.length in listOf(20,22) && line.take(4) in setOf("486B","416B","87F1") -> 6
            else -> return null
        }
        if (!line.startsWith(service,offset)) return null
        val source = if (offset == 0) "Unknown" else line.substring(4,6)
        val slots = line.substring(offset+2,offset+14).chunked(4).dropLastWhile { it=="0000" }
        if ("0000" in slots || "FFFF" in slots) return null
        codes.getOrPut(source) { mutableListOf() }.addAll(slots.map(::dtc))
    }
    return codes.map { (source,values) ->
        Reading(label,source,values.joinToString().ifEmpty { "0 codes" },"")
    }.ifEmpty { null }
}

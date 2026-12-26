package com.avirup.elmobdscanner

/*
 * Decodes the replies that readings() in Telemetry.kt cannot handle by itself.
 *
 *   payloads()            joins a reply that was too long for one line
 *   dtc()                 turns two bytes into a fault code such as P0301
 *   diagnosticReadings()  fault codes, VIN, freeze frames and adapter information
 *   decodeCan()           grouped requests such as 010C0D0B, on CAN cars
 *   legacyCodes()         fault codes from cars older than CAN
 *
 * CAN is the network between the computers in most cars since about 2008. The first group is used
 * by fault scans and other tests. decodeCan() also runs during live preview and trips.
 */

/**
 * Finds every complete reply that starts with [service], and says which ECU sent each one. "43",
 * for example, is the answer to a fault code request. The result is a list of (ECU, bytes) pairs.
 *
 * One CAN message carries at most 8 bytes, so an ECU sends a longer reply in numbered pieces and
 * the adapter shows one on each line. The first digit after the ECU's address says what it is:
 *
 *     7E8 04 43 01 03 01           0: the whole reply. 4 bytes follow
 *     7E8 10 08 43 03 03 01 04 20  1: the first piece of a reply that is 8 bytes long
 *     7E8 21 01 71 00 00 00 00 00  2: a later piece, number 1. The zeros at the end are filler
 *
 * If a piece is missing or out of order, the whole reply is left out. Half a list of fault codes
 * could look like a complete one. The raw text is still saved, so nothing is hidden.
 */
internal fun payloads(raw: String, service: String): List<Pair<String, String>> {
    // A reply still being put together. A class can live inside a function if nothing else needs it.
    // length and data count hexadecimal digits, two for each byte.
    class Pending(val length: Int, var data: String, var sequence: Int = 1)
    // One for each ECU, because pieces from two ECUs can arrive mixed together.
    val pending = mutableMapOf<String, Pending>()
    val complete = mutableListOf<Pair<String, String>>()
    for (line in raw.lines()) {
        val s = line.uppercase().filterNot { it.isWhitespace() }
        // Skip anything that is not hexadecimal, such as "NO DATA" or "SEARCHING...".
        if (s.length < 4 || !s.matches(Regex("[0-9A-F]+"))) continue
        // An ECU's address is 3 digits (7E8) or, on some cars, 8 digits (18DAF110). Everything after
        // it comes in pairs, so an odd number of digits in total means a 3 digit address.
        val wide = s.startsWith("18DAF1") && s.length % 2 == 0
        if (!wide && s.length % 2 == 0) {
            // No address, so we cannot tell which ECU this came from.
            if (s.startsWith(service)) complete.add("Unknown" to s)
            continue
        }
        val offset = if (wide) 8 else 3
        if (s.length !in offset+4..offset+16) continue
        val source = s.take(offset)
        // The byte after the address: its first digit is the kind of piece. "shr 4" below picks out
        // that first digit, and "and 15" picks out the second.
        val pci = s.substring(offset, offset + 2).toInt(16)
        val data = s.drop(offset + 2)
        when (pci shr 4) {
            0 -> singleFrameBody(s.drop(offset))?.let { complete.add(source to it) }
            // First piece. Note the full length and keep what arrived.
            1 -> {
                pending.remove(source)
                val length = s.substring(offset+1, offset+4).toInt(16)
                if (data.length == 14 && length >= 8) pending[source] = Pending(length * 2, data.drop(2))
            }
            // Later piece. It must be the very next one: 1, 2 ... 15, then 0, 1 and so on.
            2 -> {
                val part = pending[source] ?: continue
                if ((pci and 15) != part.sequence) {
                    pending.remove(source)
                    continue
                }
                part.data += data
                part.sequence = (part.sequence + 1) % 16
                // Everything has arrived. take() cuts off the filler.
                if (part.data.length >= part.length) {
                    complete.add(source to part.data.take(part.length))
                    pending.remove(source)
                }
            }
        }
    }
    return complete.filter { it.second.startsWith(service) }
}

/**
 * Turns two bytes, as four digits, into a fault code (DTC, diagnostic trouble code).
 *
 * The last three digits stay as they are. The first holds two things: which part of the car (P for
 * engine and gearbox, C for chassis, B for body, U for the network), and the code's first digit.
 * Each letter covers four values: 0 to 3 are P0 to P3, 4 to 7 are C0 to C3, and so on.
 * So "0301" is P0301, and "C123" is U0123.
 */
internal fun dtc(pair: String): String {
    val nibble = pair.first().digitToInt(16)
    return "${"PCBU"[nibble / 4]}${nibble % 4}${pair.drop(1)}"
}

/**
 * Puts the bytes of one diagnostic reply into words. Gives null if they do not make sense, so the
 * caller reports the reply as unavailable.
 */
private fun describe(command: String, body: String): String? {
    // The reply repeats the command, with 4 as the first digit in place of 0. Skip over it.
    val data = body.drop(command.length)
    // Fault codes: 03 stored, 07 pending, 0A permanent. First a count, then two bytes for each code.
    if (command in listOf("03", "07", "0A")) {
        if (data.length < 2) return null
        val count = data.take(2).toInt(16)
        // The count must match what arrived. "0 codes" is only said if the car itself said zero.
        if (data.length != 2 + 4 * count) return null
        return data.drop(2).take(4 * count).chunked(4).joinToString { dtc(it) }.ifEmpty { "0 codes" }
    }
    if (data.isEmpty()) return null
    // Freeze frame: readings the car saved at the moment a fault appeared. PID 02 is the fault that
    // caused it. The others are ordinary readings, so readings() can decode them.
    if (command.startsWith("02")) {
        val pid = command.substring(2, 4)
        if (pid == "02" && data.length == 4) return if (data == "0000") "No freeze DTC" else dtc(data)
        if (pid.toInt(16) in names) {
            val values = readings("01$pid", "41$pid$data").filter { it.quality == "valid" }
            if (values.isNotEmpty()) return values.joinToString { "${it.signal} ${it.value} ${it.unit}" }
        }
    }
    // Results of the car's self-tests, 9 bytes for each: which monitor, which test, the unit, then the
    // measured value with its lowest and highest allowed values. Shown without converting the units.
    if (command.startsWith("06") && !command.endsWith("00") && (data.length + 2) % 18 == 0) {
        return body.drop(2).chunked(18).joinToString { record ->
            "MID ${record.take(2)} TID ${record.substring(2,4)} scale ${record.substring(4,6)}" +
                " raw value/min/max ${record.drop(6).chunked(4).joinToString("/")}"
        }
    }
    // VIN, calibration ID and ECU name are text. Each byte is one letter: 41 is "A". Bytes that are
    // not printable are filler. The first byte only counts items, so it is skipped.
    if (command in listOf("0902", "0904", "090A")) {
        val ascii = data.drop(2).chunked(2).map { it.toInt(16).toChar() }
            .filter { it.code in 32..126 }.joinToString("").trim()
        if (ascii.isNotEmpty()) return ascii
    }
    // CVN is a checksum of the ECU's software. The tracking counters say how often tests have run.
    if (command == "0906") return "CVN " + data.drop(2).chunked(8).joinToString()
    if (command == "0908") return "Tracking counters " + data.drop(2).chunked(4).joinToString { it.toInt(16).toString() }
    // Unknown, but the car did answer, so show the bytes as they are.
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

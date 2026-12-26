package com.avirup.elmobdscanner

import java.util.Locale
import kotlin.math.ceil

/*
 * The first conversation with a car, and the checks that decide if a reply can be trusted.
 *
 *   discover()        sets up the adapter and asks which standard readings the car supports
 *   canMessage()      accepts a reply only if it is one complete message from one ECU
 *   frame()           the same idea for one line, on CAN and on older cars
 *   singleFrameBody() removes the length and the filler from a one line message
 *
 * discover() runs after every connection, including a reconnect during a trip. DiscoveryController
 * starts it on a thread of its own. The checks below it are used all the time, by almost everything
 * that decodes a reply.
 */

// A number from 0 to 255 as two hexadecimal digits: 12 becomes "0C".
internal fun hex(value: Int) = "%02X".format(Locale.US, value)

internal const val CAN_6 = "ISO 15765-4 CAN · 11-bit · 500 kbit/s"

// Reference only. Always poll from the connected ECU's fresh support map.

private val canLine = Regex("(?:[0-9A-F]{3}|18DAF1[0-9A-F]{2})([0-9A-F]{2}){2,8}")

// A CAN single frame declares its payload length before any adapter padding.
// Callers validate hexadecimal input and decide which responder IDs are admissible.
internal fun singleFrameBody(frame: String): String? {
    if (frame.length !in 4..16 || frame.length % 2 != 0 || frame[0] != '0') return null
    val size = frame[1].digitToInt(16)
    if (size !in 1..7 || frame.length < 2+size*2) return null
    return frame.substring(2,2+size*2)
}

// Accept one complete CAN ISO-TP message. Reject extra responders, stale lines,
// missing frames and truncated groups even when the first PID looks correct.
internal fun labMessage(raw: String) = canMessage(raw,null)

internal fun canMessage(raw: String, target: String?): Pair<String,String>? {
    val lines = raw.lines().map { it.filterNot(Char::isWhitespace).uppercase() }.filter { it.isNotEmpty() }
    if (lines.isEmpty() || lines.any { !canLine.matches(it) }) return null
    val id = lines.first().take(if (lines.first().length % 2 == 0) 8 else 3)
    if (id != target && id.length == 3 && id.toInt(16) !in 0x7E8..0x7EF) return null
    if (lines.any { !it.startsWith(id) || (it.length-id.length)%2 != 0 }) return null
    val first = lines.first().drop(id.length)
    if (lines.size == 1) return singleFrameBody(first)?.let { id to it }
    if (first[0] != '1' || first.length != 16) return null
    val len = first.substring(1,4).toInt(16)
    // Keep the polling limit. Targeted surveys may return longer ISO-TP records.
    val limit = if (id == target) 4095 else 64
    if (len !in 8..limit || lines.size != 1 + ceil((len-6)/7.0).toInt()) return null
    val data = StringBuilder(first.drop(4))
    for (i in 1..lines.lastIndex) {
        val part = lines[i].drop(id.length)
        if (!part.startsWith(hex(0x20+(i and 15))) || (i < lines.lastIndex && part.length != 16)) return null
        data.append(part.drop(2))
    }
    return if (data.length >= len*2) id to data.substring(0,len*2) else null
}

// One ECU's answer to "which PIDs do you support?": who said it, and 32 yes/no bits.
private data class Bitmap(val source: String?, val bits: Long)

// Headerless, 11/29-bit CAN with a single-frame length, or three-byte K-line/J1850
// headers with optional checksum. Never search arbitrary payloads for a 41 marker.
internal data class Frame(val source: String?, val payload: String)

internal fun frame(line: String, pid: Int, bytes: Int): Frame? {
    val data = line.uppercase().filterNot { it.isWhitespace() }.removePrefix("SEARCHING...")
    if (!data.matches(Regex("[A-F0-9]+"))) return null
    val length = 4 + 2 * bytes
    // Share ISO-TP length checks with polling. Ignore padding only outside the declared body.
    val header = when {
        data.length % 2 == 1 -> 3
        data.startsWith("18DAF1") || data.length >= length + 10 -> 8
        else -> 0
    }
    if (header != 0) {
        val source = data.take(header)
        val body = singleFrameBody(data.drop(header)) ?: return null
        if (body.length != length || !body.startsWith("41" + hex(pid))) return null
        return Frame(source,body.drop(4))
    }
    val offset = when (data.length - length) {
        0 -> 0
        6, 8 -> 6
        else -> return null
    }
    if (!data.startsWith("41" + hex(pid), offset)) return null
    val source = if (offset == 0) null else data.substring(4,6)
    return Frame(source, data.substring(offset + 4, offset + length))
}

// Reads one line as a support answer. The value is 4 bytes, so 32 bits. Null if it is anything else.
private fun decode(line: String, base: Int) = frame(line, base, 4)?.let {
    Bitmap(it.source, it.payload.toLong(16))
}

/**
 * Prepares the adapter, then asks the car which standard readings it supports.
 *
 * The car answers 0100 with 32 bits. Counting from the left, the first bit is for PID 01, the next
 * for PID 02, and so on. The last one is special: it means "I also support PIDs in the next group,
 * so ask 0120". That continues with 0140, 0160 and so on until an answer has its last bit off. The
 * app never has to try every PID one by one.
 *
 * The caller passes in three things:
 * - [advertised]: an empty set, filled here with every PID the car says it supports.
 * - [onMap]: called with each answer, for code that needs the details for each ECU.
 * - [ask]: sends a command and returns the raw reply. This function knows nothing about Bluetooth.
 *
 * Returns a summary for people to read, shown on screen and saved.
 */
internal fun discover(advertised: MutableSet<Int>,
                      onMap: (SupportPage) -> Unit = {}, ask: (String) -> String): String {
    // The first useful line of the adapter's answer, or "Unknown". Skips a repeat of the command.
    fun value(command: String) = ask(command).lines().map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.equals(command, true) && it != "?" } ?: "Unknown"

    // Restart the adapter and ask its name. Then turn off repeating commands (E), extra line breaks
    // (L), spaces (S) and sender addresses (H). SP0 means "work out the car's protocol yourself".
    listOf("ATZ", "ATI", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { ask(it) }
    // The first question to the car. The adapter tries one protocol after another until the car
    // answers, so this can take many seconds.
    val initial = ask("0100").lines().mapNotNull { decode(it, 0) }
    // Now the adapter knows the protocol. Ask for its name, its number and the battery voltage.
    val protocol = value("ATDP")
    val number = value("ATDPN")
    val voltage = value("ATRV")
    val description = when (number.uppercase()) {
        "6", "A6" -> CAN_6
        else -> protocol
    }
    val header = "Protocol: $description ($number)\nAdapter: $voltage"
    // Ask again with sender addresses on, to learn which ECU said what. If that does not work, turn
    // them off again and use the first answer. The app then works without knowing who replied.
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
    // base is where this group starts: 0, then 32 (hexadecimal 20), 64 (40) and so on.
    var base = 0
    while (true) {
        // The ECUs that say they have a next group.
        val next = mutableSetOf<String?>()
        // Usually one ECU, but there may be several. Each gives its own answer.
        for ((index, map) in maps.withIndex()) {
            val (source, bits) = map
            val page = SupportPage(source,base,bits)
            onMap(page)
            val pids = page.pids
            advertised.addAll(pids)
            val label = source?.let { "ECU $it" } ?: "Source unknown · reply ${index + 1}"
            results += "$label · 01${hex(base)} · ${pids.size} advertised\n" +
                pids.joinToString("   ") { "01" + hex(it) + (names[it]?.let { n -> " $n" } ?: "") }
            // The last bit of the 32.
            if (bits and 1L != 0L) next += source
        }
        // Finished: nobody has more, or this was the last group the standard allows.
        if (next.isEmpty() || base == 0xE0) break
        base += 32
        val command = "01" + hex(base)
        maps = ask(command).lines().mapNotNull { decode(it, base) }
            .filter { it.source in next || null in next }
        // An ECU promised a next group but did not send it. Note that instead of ignoring it.
        for (source in next) {
            if (maps.none { it.source == source }) {
                results += "$command unresolved · ${source ?: "unknown source"}"
            }
        }
        if (maps.isEmpty()) break
    }
    return header + "\n\n" + results.joinToString("\n\n")
}

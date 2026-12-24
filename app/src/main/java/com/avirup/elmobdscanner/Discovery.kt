package com.avirup.elmobdscanner

import java.util.Locale
import kotlin.math.ceil

internal fun hex(value: Int) = "%02X".format(Locale.US, value)

internal const val CAN_6 = "ISO 15765-4 CAN · 11-bit · 500 kbit/s"

// Reference only. Always poll from the connected ECU's fresh support map.
private val eonReference = mapOf(0x00 to 0xBC3EB013L, 0x20 to 0x8005A001L, 0x40 to 0x68000000L)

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

private fun decode(line: String, base: Int) = frame(line, base, 4)?.let {
    Bitmap(it.source, it.payload.toLong(16))
}

internal fun discover(advertised: MutableSet<Int>,
                      onMap: (SupportPage) -> Unit = {}, ask: (String) -> String): String {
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
            val page = SupportPage(source,base,bits)
            onMap(page)
            if (source == "7E8") observed[base] = bits
            val pids = page.pids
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

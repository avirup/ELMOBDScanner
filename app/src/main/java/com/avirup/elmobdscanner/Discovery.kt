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

// What a line of a CAN reply must look like: a sender address of 3 digits, or 8 digits starting with
// 18DAF1, and then 2 to 8 bytes.
private val canLine = Regex("(?:[0-9A-F]{3}|18DAF1[0-9A-F]{2})([0-9A-F]{2}){2,8}")

/**
 * Takes the useful part out of a one line CAN message, or gives null if it is not one.
 *
 * [frame] is the line without the sender's address, for example 04 41 0C 1A F8 AA AA AA. The first
 * digit, 0, means "this is the whole message". The second is the number of bytes that follow, here 4.
 * Anything after those is filler that brings the message up to 8 bytes, so it is cut off.
 *
 * It does not check who sent the message or that the text is hexadecimal. The caller does that.
 */
internal fun singleFrameBody(frame: String): String? {
    if (frame.length !in 4..16 || frame.length % 2 != 0 || frame[0] != '0') return null
    val size = frame[1].digitToInt(16)
    // Fewer bytes than promised means the line was cut short.
    if (size !in 1..7 || frame.length < 2+size*2) return null
    return frame.substring(2,2+size*2)
}

// The usual check, for any ECU with a standard address.
internal fun labMessage(raw: String) = canMessage(raw,null)

/**
 * Accepts a reply only if it is exactly one complete message from one ECU, and joins its pieces.
 * Returns the sender's address and the bytes, or null for anything else: a second ECU, a line left
 * over from an earlier command, a missing piece or a line that was cut short.
 *
 * It is strict because the rest of the app relies on it. Even if the start of a damaged reply looks
 * right, the whole of it is refused. payloads() in ResponseDecoding.kt is the relaxed version, for
 * fault scans where several ECUs are expected to answer.
 *
 * [target] is the address of an ECU that was asked directly. It may use an address outside the
 * standard range and send a longer reply.
 */
internal fun canMessage(raw: String, target: String?): Pair<String,String>? {
    val lines = raw.lines().map { it.filterNot(Char::isWhitespace).uppercase() }.filter { it.isNotEmpty() }
    // Every line has to look like CAN. One stray line, such as SEARCHING..., is enough to refuse.
    if (lines.isEmpty() || lines.any { !canLine.matches(it) }) return null
    val id = lines.first().take(if (lines.first().length % 2 == 0) 8 else 3)
    // Standard replies with a short address come from 7E8 to 7EF, room for eight ECUs.
    if (id != target && id.length == 3 && id.toInt(16) !in 0x7E8..0x7EF) return null
    // All lines must come from the same ECU.
    if (lines.any { !it.startsWith(id) || (it.length-id.length)%2 != 0 }) return null
    val first = lines.first().drop(id.length)
    // One line must be a whole message. More than one must begin with a first piece, marked 1.
    if (lines.size == 1) return singleFrameBody(first)?.let { id to it }
    if (first[0] != '1' || first.length != 16) return null
    val len = first.substring(1,4).toInt(16)
    // Ordinary replies are short, so a length over 64 is a sign of damage. An ECU asked directly may
    // send up to 4095, the most this format allows. The first piece carries 6 bytes and each later one
    // up to 7, so the length also tells us how many lines there must be.
    val limit = if (id == target) 4095 else 64
    if (len !in 8..limit || lines.size != 1 + ceil((len-6)/7.0).toInt()) return null
    val data = StringBuilder(first.drop(4))
    // Later pieces are marked 21, 22, 23 and so on. Each must be the next in order, and only the last
    // may be shorter than 8 bytes.
    for (i in 1..lines.lastIndex) {
        val part = lines[i].drop(id.length)
        if (!part.startsWith(hex(0x20+(i and 15))) || (i < lines.lastIndex && part.length != 16)) return null
        data.append(part.drop(2))
    }
    return if (data.length >= len*2) id to data.substring(0,len*2) else null
}

// One ECU's answer to "which PIDs do you support?": who said it, and 32 yes/no bits.
private data class Bitmap(val source: String?, val bits: Long)

// One checked line: who sent it, if known, and only the bytes of the value.
internal data class Frame(val source: String?, val payload: String)

/**
 * Checks one line that should answer a single standard request, and takes out the value. [bytes] is
 * the size the value must have. Gives null if anything does not fit.
 *
 * Unlike canMessage(), this also understands lines without a sender and cars older than CAN. For
 * engine speed, all of these give the value 1AF8:
 *
 *     41 0C 1A F8                    no sender
 *     7E8 04 41 0C 1A F8             CAN with a 3 digit address, then the length
 *     18 DA F1 10 04 41 0C 1A F8     CAN with an 8 digit address, then the length
 *     48 6B 10 41 0C 1A F8 xx        an older car: 3 bytes of header, and perhaps a checksum
 *
 * The layout is worked out from the exact length of the line. It would be easier to search the line
 * for "410C", but those digits can also appear by chance inside other data.
 */
internal fun frame(line: String, pid: Int, bytes: Int): Frame? {
    val data = line.uppercase().filterNot { it.isWhitespace() }.removePrefix("SEARCHING...")
    if (!data.matches(Regex("[A-F0-9]+"))) return null
    // How many digits the answer itself should have: 41, the PID, then the value.
    val length = 4 + 2 * bytes
    // How many digits the CAN address takes, or 0 if this is not CAN with an address.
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
    // Not CAN with an address. The extra digits show what is in front: none, or a 3 byte header (6
    // digits) with or without a checksum behind (2 more). Its third byte is the sender.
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

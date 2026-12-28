package com.avirup.elmobd.scanner

import com.avirup.elmobd.engine.WireEvent
import com.avirup.elmobd.engine.WireEvent.Kind

// What was said over the last connection, in memory only.
class ConnectionLog {
    private val events = ArrayDeque<WireEvent>()

    @Synchronized fun add(event: WireEvent) {
        if (events.size == LIMIT) events.removeFirst()
        events.addLast(event)
    }
    @Synchronized fun clear() = events.clear()
    @Synchronized fun all(): List<WireEvent> = events.toList()

    companion object { const val LIMIT = 2_000 }
}

// A late CAN continuation has no service or item number of its own.
private val continuation = Regex("^(?:[0-7][0-9a-fA-F]{2}|[01][0-9a-fA-F]{7})2[12]")
private val bluetoothAddress = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}")

internal fun shareable(events: List<WireEvent>): List<String> = buildList {
    // Start closed. A note may be a gap or an unconfirmed write, regardless of its wording.
    var hide = true
    var possibleLateReply = false
    for (event in events) {
        when (event.kind) {
            Kind.Sent -> {
                possibleLateReply = hide
                hide = event.text == "0902"
            }
            Kind.Note -> hide = true
            else -> Unit
        }
        val private = when (event.kind) {
            Kind.Received -> hide || event.mayContainVin(possibleLateReply)
            Kind.Stray -> true
            else -> false
        }
        add(if (private || bluetoothAddress.containsMatchIn(event.text))
            WireEvent(event.at, Kind.Note, "Left out for privacy").line() else event.line())
    }
}

private fun WireEvent.mayContainVin(late: Boolean): Boolean {
    if ("4902" in text.filterNot { it.isWhitespace() }) return true
    return late && text.lineSequence().any { continuation.containsMatchIn(it.filterNot(Char::isWhitespace)) }
}

// Control characters stay visible, so a saved report can become a test case.
internal fun WireEvent.line(): String {
    val sign = when (kind) {
        Kind.Sent -> "→"
        Kind.Received -> "←"
        Kind.Interrupt -> "‖"
        Kind.Stray -> "?"
        Kind.Note -> "·"
    }
    val shown = text.map { c -> when {
        c == '\r' -> "\\r"
        c == '\n' -> "\\n"
        kind != Kind.Note && c !in ' '..'~' -> "\\x%02X".format(c.code)
        else -> c.toString()
    } }.joinToString("")
    return "%7d %s %s".format(at.inWholeMilliseconds, sign, shown)
}

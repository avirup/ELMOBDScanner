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

private const val VIN_REQUEST = "0902"

// The log without the VIN, for sharing. It goes by position and not by content, so a damaged reply is left out too.
internal fun shareable(events: List<WireEvent>): List<String> = buildList {
    // The request that belongs to the first reply can be gone already.
    var unsure = true
    var asked = false
    // A late piece can still arrive after the next request.
    var late = false
    for (event in events) {
        val request = event.kind == Kind.Sent || (event.kind == Kind.Note && event.text.startsWith("Write unconfirmed"))
        if (request) {
            late = asked
            asked = event.text.endsWith(VIN_REQUEST)
            unsure = false
        } else if (event.kind == Kind.Note && event.text.endsWith("events lost")) unsure = true
        val private = when (event.kind) {
            Kind.Received -> unsure || asked || event.holdsVinReply
            Kind.Stray -> unsure || asked || late || event.holdsVinReply
            else -> false
        }
        add(if (private) WireEvent(event.at, Kind.Note, "Left out, because it can hold the VIN").line() else event.line())
    }
}

private val WireEvent.holdsVinReply get() = "4902" in text.filterNot { it.isWhitespace() }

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

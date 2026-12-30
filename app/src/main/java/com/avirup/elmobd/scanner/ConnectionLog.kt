package com.avirup.elmobd.scanner

import com.avirup.elmobd.engine.WireEvent
import com.avirup.elmobd.engine.WireEvent.Kind
import java.util.Locale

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
private val continuation = Regex("^(?:[0-7][0-9a-fA-F]{2}|[01][0-9a-fA-F]{7})2[0-9a-fA-F]")
private val identityReads = setOf("0902", "22F190", "22F18C")
private val bluetoothAddress = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}")

internal fun shareable(events: List<WireEvent>): List<String> = buildList {
    // Start closed. A note may be a gap or an unconfirmed write, regardless of its wording.
    var hide = true
    var possibleLateReply = false
    for (event in events) {
        when (event.kind) {
            Kind.Sent -> {
                possibleLateReply = hide
                hide = event.text in identityReads
            }
            Kind.Note -> hide = true
            else -> Unit
        }
        val private = when (event.kind) {
            Kind.Received -> hide || event.mayContainIdentity(possibleLateReply)
            Kind.Stray -> true
            else -> false
        }
        add(if (private || bluetoothAddress.containsMatchIn(event.text))
            WireEvent(event.at, Kind.Note, "Left out for privacy").line() else event.line())
    }
}

private fun WireEvent.mayContainIdentity(late: Boolean): Boolean {
    val compact = text.filterNot { it.isWhitespace() }.uppercase()
    if ("4902" in compact || "62F190" in compact || "62F18C" in compact) return true
    return late && text.lineSequence().any { continuation.containsMatchIn(it.filterNot(Char::isWhitespace)) }
}

// Control characters stay visible, so a saved report can become a test case.
internal fun WireEvent.line(): String {
    val sign = when (kind) {
        Kind.Sent -> "→"
        Kind.Received -> "←"
        Kind.Stray -> "?"
        Kind.Note -> "·"
    }
    val shown = text.map { c -> when {
        c == '\r' -> "\\r"
        c == '\n' -> "\\n"
        kind != Kind.Note && c !in ' '..'~' -> "\\x%02X".format(Locale.ROOT, c.code)
        else -> c.toString()
    } }.joinToString("")
    return "%7d %s %s".format(Locale.ROOT, at.inWholeMilliseconds, sign, shown)
}

// The adapter's address and the saved car are never part of it.
internal fun connectionReport(events: List<WireEvent>, version: String, phone: String) = buildString {
    appendLine("Connection log · $version")
    appendLine("Phone $phone")
    appendLine("Milliseconds since the app started")
    for (line in shareable(events)) appendLine(line)
}

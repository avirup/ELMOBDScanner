package com.avirup.elmobdscanner

// Reads the saved text of a parked scan. Works offline and for older reports.
// Every result keeps its own ECU. A missing reply is never a clean or cleared result.
internal enum class FaultKind(val command: String, val title: String) {
    Stored("03", "Stored"), Pending("07", "Pending"), Permanent("0A", "Permanent")
}

private data class ScanRow(val command: String, val signal: String, val source: String, val value: String)

private val rowTitle = Regex("([0-9A-Z]{2,6}) · (.+) · ([^·]+)")
private val faultCode = Regex("[PCBU][0-3][0-9A-F]{3}")
private val lampState = Regex("MIL (on|off) · (\\d+) codes")
private val numberValue = Regex("-?\\d+(\\.\\d+)?( V)?")

internal class ScanReport(text: String) {
    private val rows = text.split("\n\n").mapNotNull { block ->
        val lines = block.lines()
        rowTitle.matchEntire(lines.first())?.destructured?.let { (cmd,signal,source) ->
            ScanRow(cmd,signal,source,lines.getOrNull(1).orEmpty().trim())
        }
    }
    val saved = rows.isNotEmpty()
    val scanner = text.lineSequence().drop(1).firstOrNull().orEmpty().trim(' ','·')
    // The reason replaces "Scan complete" when a scan ends early.
    val complete = text.lineSequence().any { it == "Scan complete" }

    private fun parse(value: String): Set<String>? = if (value == "0 codes") emptySet() else
        value.split(", ").takeIf { list -> list.all(faultCode::matches) }?.toSet()

    // Null when this ECU gave no usable reply to the request.
    fun faults(kind: FaultKind, source: String): Set<String>? =
        rows.filter { it.command == kind.command && it.source == source }.mapNotNull { parse(it.value) }
            .takeIf { it.isNotEmpty() }?.flatten()?.toSet()

    fun lamp(source: String): String? = value("0101",source) { lampState.matches(it) }

    fun readiness(source: String): Map<String,String>? = value("0101",source) { ": " in it }
        ?.split(" · ")?.filter { ": " in it }?.associate { it.substringBefore(": ") to it.substringAfter(": ") }

    val voltage get() = rows.firstOrNull { it.command == "ATRV" && numberValue.matches(it.value) }?.value

    private fun value(command: String, source: String, usable: (String) -> Boolean) =
        rows.firstOrNull { it.command == command && it.source == source && usable(it.value) }?.value

    // Only sources that answered a fault or readiness request with something usable.
    val sources = rows.map { it.source }.distinct().filter { id ->
        FaultKind.entries.any { faults(it,id) != null } || lamp(id) != null || readiness(id) != null
    }.sorted()

    // Null unless the scan finished, no code was reported and at least one request
    // was answered by every ECU. Requests without a reply are always named.
    val emptyResult: String? get() {
        if (!complete || sources.isEmpty()) return null
        val replies = FaultKind.entries.associateWith { kind -> sources.map { faults(kind,it) } }
        if (replies.values.flatten().any { !it.isNullOrEmpty() }) return null
        val (read,missing) = FaultKind.entries.partition { kind -> replies.getValue(kind).none { it == null } }
        fun names(list: List<FaultKind>) = list.joinToString(" or ") { it.title.lowercase() }
        if (read.isEmpty()) return null
        return "No " + names(read) + " codes reported." +
            if (missing.isEmpty()) "" else " No usable reply for " + names(missing) + " codes from every ECU."
    }
}

internal data class FaultChange(val source: String, val kind: FaultKind, val before: Set<String>?, val after: Set<String>?) {
    val added = if (before == null || after == null) emptySet() else after - before
    val gone = if (before == null || after == null) emptySet() else before - after
    val kept = if (before == null || after == null) emptySet() else before intersect after
    val note get() = when {
        before == null && after == null -> "No usable reply in either scan"
        before == null -> "Now " + after!!.codes() + " · no usable reply before the drive"
        after == null -> "Was " + before.codes() + " · no usable reply after the drive"
        added.isEmpty() && gone.isEmpty() -> if (kept.isEmpty()) "No codes in either scan" else "Unchanged · " + kept.codes()
        else -> listOfNotNull(added.takeIf { it.isNotEmpty() }?.let { "New · " + it.codes() },
            gone.takeIf { it.isNotEmpty() }?.let { "No longer reported · " + it.codes() },
            kept.takeIf { it.isNotEmpty() }?.let { "Unchanged · " + it.codes() }).joinToString("\n")
    }
}

internal fun Set<String>.codes() = sorted().joinToString().ifEmpty { "0 codes" }

internal class GuidedComparison(val before: ScanReport, val after: ScanReport) {
    val sources = (before.sources + after.sources).distinct().sorted()
    val faults = sources.flatMap { id ->
        FaultKind.entries.map { FaultChange(id,it,before.faults(it,id),after.faults(it,id)) }
    }
    val added get() = faults.flatMap { it.added }.distinct().size
    val gone get() = faults.flatMap { it.gone }.distinct().size
    // An unsupported request is missing from both scans and is not a lost result.
    val missing get() = faults.count { (it.before == null) != (it.after == null) }

    fun lamp(source: String): String {
        val old = before.lamp(source) ?: "no usable reply"
        val new = after.lamp(source) ?: "no usable reply"
        return if (old == new) old else "$old → $new"
    }

    // Null means that at least one scan has no readiness for this ECU.
    fun readiness(source: String): List<String>? {
        val old = before.readiness(source) ?: return null
        val new = after.readiness(source) ?: return null
        return (old.keys + new.keys).filter { old[it] != new[it] }
            .map { it + " · " + (old[it] ?: "not reported") + " → " + (new[it] ?: "not reported") }
    }

    val summary get() = when {
        faults.none { it.before != null && it.after != null } -> "No fault results could be compared."
        missing > 0 -> "$added new · $gone no longer reported · $missing could not be compared"
        added == 0 && gone == 0 -> "No fault code changes"
        else -> "$added new · $gone no longer reported"
    }
}

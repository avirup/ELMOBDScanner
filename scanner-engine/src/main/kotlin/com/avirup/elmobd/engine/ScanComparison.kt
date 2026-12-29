package com.avirup.elmobd.engine

import com.avirup.elmobd.core.FaultKind

// What changed between two scans of one car. A list that either scan could not read in full proves nothing, so its
// codes are never called new or gone.
class ScanComparison(before: DiagnosticScan, after: DiagnosticScan) {
    class Moved(val code: String, val ecu: String, val was: Set<FaultKind>, val now: Set<FaultKind>)
    class CheckChange(val ecu: String, val name: String, val complete: Boolean)

    val added = mutableListOf<FoundCode>()
    val gone = mutableListOf<FoundCode>()
    val moved = mutableListOf<Moved>()
    val unsure = mutableListOf<FoundCode>()
    // Lists missing from either scan, including both.
    val unread = sortedSetOf<FaultKind>()
    var missingChecks = false
        private set
    val checks = mutableListOf<CheckChange>()
    // Before and after. Null when it is the same or not known.
    val light: Pair<Boolean, Boolean>?

    init {
        for (id in (before.ecus + after.ecus).map { it.ecu }.distinct()) {
            // An ECU that is missing from a scan said nothing at all.
            val old = before.ecus.find { it.ecu == id } ?: EcuScan(id)
            val new = after.ecus.find { it.ecu == id } ?: EcuScan(id)
            FaultKind.entries.filterTo(unread) { old.missing(it) || new.missing(it) || old.knows(it) != new.knows(it) }
            compareCodes(old, new)
            compareChecks(old, new)
        }
        val was = before.light
        val now = after.light
        light = if (was != null && now != null && was != now) was to now else null
    }

    val same get() = !missingChecks && unread.isEmpty() && added.isEmpty() && gone.isEmpty() && moved.isEmpty() && unsure.isEmpty() && checks.isEmpty() && light == null

    private fun compareCodes(old: EcuScan, new: EcuScan) {
        for (code in (old.faults.values + new.faults.values).flatMap { it.codes }.distinct()) {
            val was = old.kindsOf(code)
            val now = new.kindsOf(code)
            // A change needs complete evidence for the affected lists in both scans.
            val sure = (was + now).all { old.knows(it) && new.knows(it) }
            when {
                was == now -> {}
                !sure -> unsure.add(FoundCode(code, new.ecu, was + now))
                was.isEmpty() -> added.add(FoundCode(code, new.ecu, now))
                now.isEmpty() -> gone.add(FoundCode(code, old.ecu, was))
                else -> moved.add(Moved(code, new.ecu, was, now))
            }
        }
    }

    private fun compareChecks(old: EcuScan, new: EcuScan) {
        if (old.status == null || new.status == null) {
            missingChecks = true
            return
        }
        val was = old.status.checks.associateBy { it.id }
        for (check in new.status.checks) {
            val earlier = was[check.id] ?: continue
            if (earlier.complete != check.complete) checks.add(CheckChange(new.ecu, check.name, check.complete))
        }
    }
}

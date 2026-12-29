package com.avirup.elmobd.diagnostics

import com.avirup.elmobd.core.FaultCode
import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.MonitorResult
import com.avirup.elmobd.core.Readiness
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.EcuScan
import com.avirup.elmobd.engine.FoundCode
import com.avirup.elmobd.engine.ScanComparison
import com.avirup.elmobd.engine.ScanEnd
import com.avirup.elmobd.engine.ScanState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.engine.ScanVerdict
import com.avirup.elmobd.ui.numberText
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// All words of a scan, for the screen and the shared report.
internal fun headline(scan: DiagnosticScan): String = when (scan.verdict) {
    ScanVerdict.Codes -> {
        val count = if (scan.codes.size == 1) "1 fault code" else "${scan.codes.size} fault codes"
        if (scan.whole) count else "$count · Scan incomplete"
    }
    ScanVerdict.Incomplete -> "Scan incomplete"
    ScanVerdict.LightOnly -> "Warning light on, but no stored codes"
    // A list that never came could still hold codes.
    ScanVerdict.NoCodes -> if (scan.unread.isEmpty()) "No fault codes" else "No stored fault codes"
}

// Why the headline is not the whole story. Null when it is.
internal fun caution(scan: DiagnosticScan): String? = when {
    scan.end != null && scan.end != ScanEnd.Complete -> "The scan did not finish: ${scan.end!!.label.lowercase()}. There can be more codes."
    scan.whole -> null
    scan.verdict == ScanVerdict.Codes -> "Not every list was read completely. There can be more codes."
    else -> "The car's replies were missing or damaged. This does not mean that there are no codes."
}

// A list that could not be shown in full. A missing reply is never shown as "none".
internal fun listNote(scan: DiagnosticScan, kind: FaultKind): String? {
    val name = "${kind.name} codes"
    val heard = scan.ecus.any { it.faults[kind] != null }
    return when {
        kind in scan.unread -> if (heard) "$name: incomplete reply" else "$name: no usable reply"
        !heard && scan.ecus.any { kind in it.refused } -> "$name: not offered by this car"
        else -> null
    }
}

internal fun listNotes(scan: DiagnosticScan) = FaultKind.entries.mapNotNull { listNote(scan, it) }

internal fun kinds(code: FoundCode) = code.kinds.sorted().joinToString { it.name }

internal fun describe(code: String): String =
    FaultCode.description(code) ?: if (FaultCode.isMakersOwn(code)) "Manufacturer code" else "No description in this app"

internal fun light(scan: DiagnosticScan) = when (scan.light) {
    true -> "On"
    false -> "Off"
    null -> "No usable reply"
}

internal fun checks(ecu: EcuScan): List<Readiness.Check>? = ecu.status?.checks

internal fun checks(scan: DiagnosticScan): String {
    val known = scan.ecus.mapNotNull(::checks)
    val all = known.flatten()
    return if (known.isEmpty()) "No usable reply" else if (all.isEmpty()) "None on this car" else "${all.count { it.complete }} of ${all.size} ready"
}

internal fun ecuName(ecu: EcuScan) = ecu.name?.let { "$it · ${ecu.ecu}" } ?: "ECU ${ecu.ecu}"

internal const val NOT_REPAIRED = "\"No longer reported\" does not mean repaired. The car may need more driving to find it again."

// One line for each change. Never says that something was repaired.
internal fun changes(comparison: ScanComparison): List<String> = buildList {
    for (code in comparison.added) add("+ ${code.code} is new")
    for (code in comparison.gone) add("– ${code.code} is no longer reported")
    for (code in comparison.moved) add("${code.code} was ${words(code.was)}, now ${words(code.now)}")
    for (code in comparison.unsure) add("${code.code} could not be compared")
    comparison.light?.let { (_, now) -> add("Warning light is now ${if (now) "on" else "off"}") }
    for ((complete, list) in comparison.checks.groupBy { it.complete })
        add((if (complete) "Checks now ready: " else "Checks no longer ready: ") + list.map { it.name }.distinct().joinToString())
    if (isEmpty()) add(if (comparison.same) "Nothing changed" else "No changes detected in the available results")
    if (comparison.gone.isNotEmpty()) add(NOT_REPAIRED)
    if (comparison.missingChecks) add("Some emission checks could not be compared")
    for (kind in comparison.unread) add("${kind.name} codes: not every reply could be compared")
}

private fun words(kinds: Set<FaultKind>) = kinds.sorted().joinToString(" and ") { it.name.lowercase() }

// The readings that the ECU kept when the fault appeared, as name and value.
internal fun freezeRows(ecu: EcuScan): List<Pair<String, String>> {
    val catalogue = MeasurementCatalogue.standard
    return ecu.freeze.toSortedMap().flatMap { (pid, bytes) ->
        // Another version of the app may have known another layout.
        if (pid !in catalogue.pids || catalogue.widths(listOf(pid)).getValue(pid) != bytes.size) emptyList()
        else catalogue.values(pid, bytes).mapNotNull { (id, value) ->
            val measurement = catalogue.find(id) ?: return@mapNotNull null
            measurement.name to when (value) {
                is MeasuredValue.Number -> listOfNotNull(numberText(value, measurement), measurement.unit).joinToString(" ")
                is MeasuredValue.Code -> value.label ?: "Code ${value.code}"
                is MeasuredValue.Flags -> value.set.joinToString().ifEmpty { "None" }
                MeasuredValue.NotAvailable -> "Not available"
            }
        }
    }
}

internal fun results(ecu: EcuScan): List<MonitorResult> = ecu.monitors.toSortedMap().flatMap { (id, bytes) -> MonitorResult.list(id, bytes) }

internal fun testSummary(scan: DiagnosticScan): String {
    val failed = scan.ecus.sumOf { ecu -> results(ecu).count { it.passed == false } }
    return if (failed == 0) "ECU information and test results" else "$failed on-board ${if (failed == 1) "test" else "tests"} failed"
}

internal fun resultText(result: MonitorResult): String {
    val verdict = when (result.passed) {
        true -> "Passed"
        false -> "Outside its limits"
        null -> return "Not finished yet"
    }
    return "$verdict · ${short(result.value)} ${result.unitText ?: "(unit not known)"}, limits ${short(result.low)} to ${short(result.high)}"
}

private fun short(number: Double): String =
    BigDecimal(number).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().let { if (it.signum() == 0) "0" else it.toPlainString() }

internal fun dayAndTime(at: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    val moment = Instant.ofEpochMilli(at).atZone(zone)
    val time = moment.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    return (if (moment.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) "Today" else day(moment.toLocalDate())) + ", $time"
}

internal fun day(at: Long, zone: ZoneId = ZoneId.systemDefault()) = day(Instant.ofEpochMilli(at).atZone(zone).toLocalDate())

private fun day(date: LocalDate) = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

// Why no scan can start. Null when one can.
internal fun obstacle(scan: ScanState, trip: TripState, answering: Boolean, discovered: Boolean): String? = when {
    trip.phase == TripPhase.Saving -> "The trip is being saved."
    trip.phase == TripPhase.Waiting -> "The trip is waiting for the car. Stop recording first."
    trip.active -> "Stop recording first."
    !answering -> "Connect to the car first."
    !trip.opened -> trip.message ?: "Opening trip history…"
    scan.ready -> null
    !discovered -> "Discovering car…"
    else -> "Waiting for standard readings."
}

// For Home. The scan is the latest one, or null when there is none.
internal fun homeNote(running: Boolean, latest: DiagnosticScan?) =
    if (running) "Scanning…" else if (latest == null) "Read fault codes and emission checks" else "Last scan ${day(latest.at)} · ${latest.name} · ${headline(latest)}"

package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.*
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.FoundCode
import com.avirup.elmobd.engine.ScanComparison
import com.avirup.elmobd.engine.ScanState
import com.avirup.elmobd.ui.design.Layout

internal const val CHECKS = "checks"
internal const val MORE = "more"
internal val FoundCode.part get() = "$code $ecu"

internal fun emptyCodeMessage(scan: DiagnosticScan) = when {
    scan.end == null -> "No codes received yet. The scan is still running."
    !scan.whole -> "The scan could not confirm whether fault codes are present."
    else -> "This result covers only the code lists the car returned."
}

@Composable
private fun ScanSummary(scan: DiagnosticScan) = GlowCard {
    val running = scan.end == null
    Text(if (running) "Scanning…" else headline(scan), style = MaterialTheme.typography.headlineSmall)
    Note("${scan.name} · ${dayAndTime(scan.at)}")
    if (!running) caution(scan)?.let {
        Text(it, Modifier.padding(top = Layout.related), color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider(Modifier.padding(vertical = Layout.gap))
    VehicleMetrics({
        Stat(if (running && scan.light == null) "Pending" else light(scan), "", "Warning light")
    }, {
        Stat(checks(scan, compact = true), "", "Checks ready")
    })
}

internal fun LazyListScope.scanContent(scan: DiagnosticScan, before: DiagnosticScan?, driven: Driven?, open: (String) -> Unit) {
    val running = scan.end == null
    val codes = scan.codes
    item { ScanSummary(scan) }
    item { CardTitle("Codes") }
    itemsIndexed(codes, key = { _, code -> code.part }) { index, fault ->
        ListCard(index, codes.size, { open(fault.part) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fault.code, Modifier.padding(end = Layout.gap), style = MaterialTheme.typography.titleMedium.digits)
                Text(kinds(fault), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            Text(describe(fault.code), style = MaterialTheme.typography.bodyMedium)
            Note("ECU ${fault.ecu}")
        }
    }
    item {
        val notes = if (running) emptyList() else listNotes(scan)
        if (codes.isEmpty() || notes.isNotEmpty()) GlowCard {
            if (codes.isEmpty()) Note(emptyCodeMessage(scan))
            notes.forEach { Note(it, Modifier.padding(top = Layout.fine)) }
        }
    }
    if (before != null) item {
        CardTitle("Changes since previous completed scan")
        GlowCard {
            Note(listOfNotNull(dayAndTime(before.at), driven?.let(::words)).joinToString(" · "))
            for (line in changes(ScanComparison(before, scan))) {
                Text(line, Modifier.padding(top = Layout.related), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    item {
        CardTitle("Checks")
        PlainCard {
            if (running && scan.ecus.all { it.readiness == null }) {
                Note("Emission checks pending", Modifier.padding(Layout.inset))
            } else CardLink("Emission checks", checks(scan), R.drawable.ic_activity) { open(CHECKS) }
            if (!running) {
                CardDivider()
                CardLink("More details", testSummary(scan), R.drawable.ic_info) { open(MORE) }
            }
        }
    }
}

@Composable
internal fun ScanControls(app: ScannerApp, state: ScanState, scan: DiagnosticScan?) = Column {
    val session = app.scanner.diagnostics
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val connection by app.scanner.connection.collectAsStateWithLifecycle()
    val discovered by app.scanner.discoveryComplete.collectAsStateWithLifecycle()
    if (state.running) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(vertical = Layout.gap), verticalAlignment = Alignment.CenterVertically) {
            Text(state.stage?.label ?: "Scanning…", Modifier.weight(1f))
            Action(if (state.stopping) "Stopping…" else "Stop", secondary = true,
                enabled = !state.stopping, onClick = session::stop)
        }
    } else {
        val later = trips(app, scan?.carId, scan?.at, if (trip.active) 0 else Long.MAX_VALUE)
        if (later != null && later.trips > 0) Note("${words(later)} since this scan. Results may have changed.")
        val problem = obstacle(state, trip, connection.car is CarState.Answering, discovered)
        state.message?.let { Note(it) }
        Note(problem ?: "Park with the ignition on. The scan only reads data.")
        FooterAction(if (scan == null) "Scan" else "Scan again", R.drawable.ic_scan_line, enabled = problem == null) {
            session.start()
        }
    }
}

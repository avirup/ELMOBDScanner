package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.diagnostics.Driven
import com.avirup.elmobd.diagnostics.NOT_REPAIRED
import com.avirup.elmobd.diagnostics.caution
import com.avirup.elmobd.diagnostics.changes
import com.avirup.elmobd.diagnostics.checks
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.diagnostics.describe
import com.avirup.elmobd.diagnostics.ecuName
import com.avirup.elmobd.diagnostics.freezeRows
import com.avirup.elmobd.diagnostics.headline
import com.avirup.elmobd.diagnostics.kinds
import com.avirup.elmobd.diagnostics.light
import com.avirup.elmobd.diagnostics.listNote
import com.avirup.elmobd.diagnostics.obstacle
import com.avirup.elmobd.diagnostics.resultText
import com.avirup.elmobd.diagnostics.results
import com.avirup.elmobd.diagnostics.since
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.FoundCode
import com.avirup.elmobd.engine.ScanComparison
import com.avirup.elmobd.engine.ScanState

private const val CHECKS = "checks"
private const val MORE = "more"
private val FoundCode.part get() = "$code $ecu"

// Also shows a scan that still runs. Then it says only what has been read so far.
internal fun LazyListScope.scanContent(scan: DiagnosticScan, before: DiagnosticScan?, driven: Driven?, open: (String) -> Unit) {
    val running = scan.end == null
    item {
        Text(if (running) "Scanning…" else headline(scan), Modifier.padding(top = 18.dp), style = MaterialTheme.typography.headlineMedium)
        Note("${dayAndTime(scan.at)} · ${scan.name}")
        if (!running) caution(scan)?.let { Note(it, Modifier.padding(top = 6.dp)) }
    }
    if (before != null) item {
        val comparison = ScanComparison(before, scan)
        Section("Since ${since(before, driven)}")
        for (line in changes(comparison)) Text(line, Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodyMedium)
        if (comparison.gone.isNotEmpty()) Note(NOT_REPAIRED)
    }
    item { Section("Codes") }
    items(scan.codes, key = { it.part }) { code -> CodeRow(code) { open(code.part) } }
    item {
        if (scan.codes.isEmpty()) Note(if (running) "None read so far." else "None was read.")
        if (!running) for (kind in FaultKind.entries) listNote(scan, kind)?.let { Note(it, Modifier.padding(top = 4.dp)) }
        Section("Checks")
        if (running && scan.ecus.all { it.readiness == null }) Note("Not read yet.") else {
            InfoRow("Warning light", light(scan))
            LinkRow("Emission checks", checks(scan)) { open(CHECKS) }
        }
        if (!running) LinkRow("More details", "ECU information and test results") { open(MORE) }
    }
}

@Composable
private fun CodeRow(code: FoundCode, onClick: () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(code.code, style = MaterialTheme.typography.titleMedium)
        Text(describe(code.code), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Note(kinds(code))
        Picture(R.drawable.ic_chevron_right, null, 19, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

// The only thing on this page that asks the car.
@Composable
internal fun ScanControls(app: ScannerApp, state: ScanState, scan: DiagnosticScan?) = Column(Modifier.padding(top = 22.dp)) {
    val session = app.scanner.diagnostics
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val connection by app.scanner.connection.collectAsStateWithLifecycle()
    val found by app.scanner.discovered.collectAsStateWithLifecycle()
    if (state.running) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (state.stopping) "Stopping…" else "Reading: ${state.stage?.label.orEmpty()}", Modifier.weight(1f))
            if (!state.stopping) Action("Stop", secondary = true, onClick = session::stop)
        }
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
    } else {
        // Trips can end while this page is open.
        val later = trips(app, scan?.carId, scan?.at, if (trip.active) 0 else Long.MAX_VALUE)
        if (scan != null && scan.codes.isNotEmpty() && later != null && later.trips > 0)
            Note("You have driven since this scan. Scan again to see what changed.", Modifier.padding(bottom = 8.dp))
        val problem = obstacle(state, trip, connection.car is CarState.Answering, found.identity.complete)
        Button({ session.start() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = problem == null) {
            Text(if (scan == null) "Scan" else "Scan again")
        }
        Note(problem ?: "Park with the ignition on. Only reads.", Modifier.padding(top = 6.dp))
        state.message?.let { Note(it, Modifier.padding(top = 6.dp)) }
    }
}

// One code, the emission checks, or everything else about the ECUs. "part" comes from scanContent.
@Composable
internal fun ScanPart(scan: DiagnosticScan, part: String, back: () -> Unit, share: () -> Unit, delete: () -> Unit) {
    val code = scan.codes.find { it.part == part }
    when (part) {
        CHECKS -> Page("Emission checks", back) {
            item { Note("The car tests itself while you drive. \"Not ready\" means that a check has not finished since the codes were cleared or the battery was disconnected.",
                Modifier.padding(top = 16.dp)) }
            items(scan.ecus) { ecu ->
                Section(ecuName(ecu))
                val list = checks(ecu)
                if (list.isNullOrEmpty()) Note(if (list == null) "No usable reply." else "None.")
                for (check in list.orEmpty()) InfoRow(check.name, if (check.complete) "Ready" else "Not ready")
            }
        }
        MORE -> Page("More details", back) {
            items(scan.ecus) { ecu ->
                Section(ecuName(ecu))
                InfoRow("Software", ecu.calibrations.joinToString().ifEmpty { "Not known" })
                if (ecu.verification.isNotEmpty()) InfoRow("Software check value", ecu.verification.joinToString())
                val tests = results(ecu)
                Note(if (tests.isEmpty()) "No test results were read." else "Results of the car's own tests:", Modifier.padding(top = 10.dp))
                for (test in tests) Text("${test.name} · test ${"%02X".format(test.test)}\n${resultText(test)}",
                    Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
            }
            if (scan.end != null) item {
                Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("Share report", onClick = share)
                    Action("Delete scan", secondary = true, onClick = delete)
                }
                Note("The report leaves out the VIN, the Bluetooth address and the car's name.", Modifier.padding(top = 8.dp))
            }
        }
        else -> Page(code?.code ?: "Fault code", back) {
            if (code == null) item { Note("This code is not in the scan.", Modifier.padding(top = 16.dp)) }
            else item {
                val ecu = scan.ecus.first { it.ecu == code.ecu }
                Text(describe(code.code), Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.titleLarge)
                InfoRow("Reported by", ecuName(ecu))
                InfoRow("Status", kinds(code))
                Section("Freeze frame")
                val rows = freezeRows(ecu)
                when {
                    ecu.freezeCode == null -> Note("None was read.")
                    ecu.freezeCode != code.code -> Note("The one of this ECU belongs to ${ecu.freezeCode}.")
                    rows.isEmpty() -> Note("It belongs to this code, but its readings could not be read.")
                    else -> {
                        Note("What this ECU measured when the fault appeared.")
                        for ((name, value) in rows) InfoRow(name, value)
                    }
                }
            }
        }
    }
}

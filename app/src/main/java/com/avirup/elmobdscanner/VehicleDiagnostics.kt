package com.avirup.elmobdscanner

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LastScan(link: AdapterLink, go: DiagnosticActions) {
    val snapshot = link.diagnostics.latestSnapshot
    val file = snapshot.lineSequence().first()
    if (file.isEmpty() || file in link.diagnostics.cycle?.files.orEmpty()) return
    SectionLabel("Last saved scan")
    if (snapshot.contains("Stopped")) Text("Incomplete scan", color = colors.error)
    TestRow(sessionTitle(file), stamp(file)) { go.review(file, false) }
}

@Composable
internal fun VehicleDiagnostics(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    val live = link.diagnostics.cycle
    // Without a connection an unfinished session can be read. It continues only once its pairing returns.
    val cycle = live ?: if (ready) null else remember(link.sessions) { link.diagnostics.unfinished(link.sessions) }
    val step = guidedStep(cycle, ready)
    val speed = 13 in link.targets
    SectionLabel("Without a drive")
    TestRow("Quick fault scan", "One parked scan. The guided session does not change") { go.choose(TestAction.FaultScan, null) }
    LastScan(link, go)
    SectionLabel("Guided session")
    if (ready && !speed) Text("A speed reading is required for parked scans.", color = colors.error)
    if (step == GuidedStep.Identify) Current(step, "Connect from Home to confirm the scanner, vehicle, ECU and protocol." +
        if (cycle != null) " Saved steps stay readable." else "")
    else if (ready) InfoRow(GuidedStep.Identify.title, link.identityLabel())
    else InfoRow(GuidedStep.Identify.title, "Saved")
    if (ready) {
        Note(link.selected?.label.orEmpty() + " · " + link.protocol +
            (link.tuning?.pair?.let { "\nECU " + it.ecu + " · " + (it.calibration ?: "calibration unknown") } ?: "\nMore than one ECU, or no ECU address"))
        val gaps = listOf(12 to "RPM", 13 to "speed", 5 to "coolant", 0x42 to "ECU voltage", 1 to "readiness")
            .filter { it.first !in link.targets }.map { it.second }
        TestRow(GuidedStep.Capabilities.title, "${link.targets.size} readings · " +
            if (gaps.isEmpty()) "no gaps in the basic set" else "not advertised · " + gaps.joinToString()) {
            go.open(DiagnosticPage.Capabilities)
        }
    } else InfoRow(GuidedStep.Capabilities.title, if (step == GuidedStep.Report) "Saved" else "Waiting")
    val hints = listOf("Save faults, readiness, freeze frames and available readings.",
        "Start while parked. Stop and save here when the drive ends.",
        "Park and scan again to compare faults, readiness and voltage.")
    listOf(TestAction.Before, TestAction.GuidedDrive, TestAction.After).forEachIndexed { i, action ->
        val item = GuidedStep.entries[i + 2]
        val file = cycle?.files?.getOrNull(i)
        when {
            file != null -> TestRow(item.title, "Saved · " + stamp(file)) { go.review(file, false) }
            item == step -> Current(step, hints[i]) {
                if (action == TestAction.GuidedDrive) {
                    Note(when {
                        link.diagnostics.fullHyundai -> "Full Hyundai capture"
                        link.eon && link.diagnostics.compareEon -> "Hyundai comparison"
                        else -> "Guided OBD"
                    })
                    cycle?.additional?.takeIf { it.isNotEmpty() }?.let { Note("Additional PIDs · " + it.keys.joinToString()) }
                }
                Button(onClick = { go.choose(action, null) }, enabled = speed && !link.managingFiles,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(item.title) }
            }
            else -> InfoRow(item.title, "Waiting")
        }
    }
    if (step == GuidedStep.Report && cycle != null) Current(step, "Compare the two scans and review the drive.") {
        Button(onClick = { go.open(DiagnosticPage.Report) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("View report") }
        OutlinedButton(onClick = { go.review(cycle.after, true) }, enabled = !link.managingFiles,
            modifier = Modifier.fillMaxWidth()) { Text("Export diagnostic drive") }
    } else InfoRow(GuidedStep.Report.title, "Waiting")
    if (ready && link.tuning?.pair?.key == null && step != GuidedStep.Report)
        Note("Keep this connection open for every step. Vehicle identity could not be verified.")
    if (live != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { go.choose(TestAction.Before, null) }, enabled = ready && !link.managingFiles) { Text("Start again") }
            var confirm by remember { mutableStateOf(false) }
            TextButton(onClick = { confirm = true }, enabled = !link.scanning) { Text("End sequence") }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                title = { Text("End this sequence?") }, text = { Text("All saved steps remain in Recordings.") },
                confirmButton = { TextButton(onClick = { link.diagnostics.resetCycle(); confirm = false }) { Text("End sequence") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
        }
    }
}

@Composable
private fun Current(step: GuidedStep, hint: String, content: @Composable ColumnScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Step ${step.ordinal + 1} of ${GuidedStep.entries.size} · ${step.title}",
            style = MaterialTheme.typography.labelMedium, color = colors.primary)
        Text(hint, style = MaterialTheme.typography.bodyMedium)
        content()
    }
    HorizontalDivider()
}

private fun ecuLabel(source: String) = if (source.startsWith("Unknown")) "ECU address unavailable" else "ECU $source"

private class ReportData(val comparison: GuidedComparison, val trip: List<Pair<String,String>>, val blocks: Boolean)

// Before, drive and after belong together only through the link saved by the after scan.
@Composable
internal fun GuidedReport(link: AdapterLink, files: List<String>, open: (String) -> Unit) {
    if (files.size != 3) return
    val (before, drive, after) = files
    val folder = LocalContext.current.filesDir
    var data by remember(files) { mutableStateOf<ReportData?>(null) }
    LaunchedEffect(files) {
        data = withContext(Dispatchers.IO) {
            ReportData(GuidedComparison(ScanReport(link.readReport(before, false)), ScanReport(link.readReport(after, false))),
                runCatching { tripSummary(File(folder, "sessions/$drive")) }.getOrDefault(emptyList()),
                link.exportParts(drive).any { it.name.endsWith("-blocks.csv") || it.name.endsWith("-pairs.csv") })
        }
    }
    val report = data
    if (report == null) {
        Text("Reading saved scans…")
        return
    }
    val c = report.comparison
    Text(c.summary, style = MaterialTheme.typography.titleMedium)
    if (!c.before.saved || !c.after.saved) Text("A scan summary is missing. Open the original for its raw replies.", color = colors.error)
    else if (!c.before.complete || !c.after.complete) Text("At least one scan ended early. Missing results are marked.", color = colors.error)
    if (c.after.scanner.isNotBlank()) Note(c.after.scanner)
    if (c.before.scanner != c.after.scanner && c.before.scanner.isNotBlank()) Note("Before the drive · " + c.before.scanner)
    for (source in c.sources) {
        SectionLabel(ecuLabel(source))
        for (change in c.faults.filter { it.source == source }) InfoRow(change.kind.title, change.note)
        InfoRow("Warning light", c.lamp(source))
        val changes = c.readiness(source)
        InfoRow("Readiness", when {
            changes == null -> "Could not be compared"
            changes.isEmpty() -> "Unchanged"
            else -> changes.joinToString("\n")
        })
    }
    InfoRow("Adapter voltage", (c.before.voltage ?: "no reading") + " → " + (c.after.voltage ?: "no reading"))
    Note("A code that is no longer reported may return. A missing reply is not a cleared fault.")
    SectionLabel("Drive")
    if (report.trip.isEmpty()) Text("Trip totals unavailable. Open the drive to review individual signals.")
    report.trip.forEach { (name, value) -> InfoRow(name, value) }
    link.recordingResult(drive)?.let { InfoRow("Coverage and interruptions", it) }
    if (report.blocks) {
        SectionLabel("Experimental findings")
        Text("This drive also holds experimental Hyundai readings. Their meanings are unverified and they do not affect the results above.")
    }
    SectionLabel("Originals")
    for (file in files) TestRow(if (file == drive) "Drive" else sessionTitle(file), stamp(file)) { open(file) }
}

@Composable
internal fun Results(link: AdapterLink, name: String) {
    var raw by rememberSaveable(name) { mutableStateOf(false) }
    val text by produceState("Loading…", name, raw) {
        value = withContext(Dispatchers.IO) { link.readReport(name, raw) }
    }
    if (!raw && listOf("-before.csv", "-after.csv", "-faults.csv").any { name.endsWith(it) }) {
        if (text == "Loading…" || !text.startsWith(name)) {
            Text(text)
            TextButton(onClick = { raw = true }) { Text("Preview raw CSV") }
            return
        }
        val scan = remember(text) { ScanReport(text) }
        if (!scan.complete) Text(text.lineSequence().firstOrNull { it.startsWith("Stopped") }
            ?.let { "Incomplete scan · " + it.removePrefix("Stopped").trimStart(' ','·') } ?: "Incomplete scan", color = colors.error)
        scan.emptyResult?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        if (scan.sources.isEmpty()) Text("No ECU gave a usable fault reply. This does not show that the vehicle has no faults.")
        for (source in scan.sources) {
            SectionLabel(ecuLabel(source))
            for (kind in FaultKind.entries) InfoRow(kind.title, scan.faults(kind, source)?.codes() ?: "No usable reply")
            InfoRow("Warning light", scan.lamp(source) ?: "No usable reply")
        }
        if ("Before → after" in text) {
            SectionLabel("Before → after")
            ReportText(text.substringAfter("Before → after").substringBefore("\n\n").trim())
        }
        val rows = text.split("\n\n").drop(1)
        for ((title, prefixes) in listOf("Readiness and MIL" to listOf("0101"),
            "Freeze frame and monitors" to listOf("02","06"), "ECU identification" to listOf("09"))) {
            val data = rows.filter { row -> prefixes.any { row.startsWith(it) } }
            if (data.isNotEmpty()) key(title) {
                var visible by rememberSaveable(name) { mutableStateOf(false) }
                TestRow(title, expanded = visible) { visible = !visible }
                if (visible) ReportText(data.joinToString("\n\n"))
            }
        }
        var full by rememberSaveable(name) { mutableStateOf(false) }
        TestRow("Full report", expanded = full) { full = !full }
        if (full) ReportText(text)
        TextButton(onClick = { raw = true }) { Text("Preview raw CSV") }
        return
    }
    TextButton(onClick = { raw = !raw }) { Text(if (raw) "Show summary" else "Show raw CSV") }
    ReportText(text)
}

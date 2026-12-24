package com.avirup.elmobdscanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun CapabilitiesPage(link: AdapterLink, go: DiagnosticActions) {
    val match = link.match
    if (match != null) {
        InfoRow("Vehicle", link.identityLabel())
        InfoRow("Protocol", link.protocol.ifBlank { "Unknown" })
        link.tuning?.pair?.calibration?.let { InfoRow("Calibration", it) }
        InfoRow("Eon comparison", match.exclusion ?: "Exact protocol, ECU and calibration match")
        SectionLabel("Responding ECUs")
        if (match.pages.isEmpty()) Text("No support map was received.")
        for ((source, pages) in match.pages.groupBy { it.responder })
            InfoRow(source?.let { "ECU $it" } ?: "Address unavailable", "${pages.flatMap { it.pids }.distinct().size} advertised")
    }
    if (link.saved.isNotBlank()) Note("Last discovery · " + link.saved.lineSequence().first())
    TestRow("Raw replies", "Replies from the current or last test") { go.open(DiagnosticPage.RawReplies) }
    if (link.active && match != null) {
        var full by rememberSaveable { mutableStateOf(false) }
        TestRow("Capability report", "Definitions, adapter, polling and request history", full) { full = !full }
        if (full) ReportText(link.capabilityReport())
    }
    SectionLabel("ECU discovery")
    Discovery(link) { go.choose(TestAction.Rediscover, null) }
}

@Composable
private fun Discovery(link: AdapterLink, rediscover: () -> Unit) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        if (it != null) link.exportScan(it)
    }
    Button(onClick = rediscover) { Text("Rediscover ECU") }
    if (link.saved.isNotBlank() && !link.scanning) {
        OutlinedButton(onClick = { save.launch("Eon-discovery.txt") }) { Text("Export saved report") }
        Note("Opening Files disconnects Bluetooth.")
        if (link.scanExportStatus.isNotBlank()) Text(link.scanExportStatus)
    }
    if (link.report.isNotEmpty()) ReportText(link.report)
    var log by remember { mutableStateOf(false) }
    if (link.transcript.isNotEmpty()) {
        TextButton(onClick = { log = !log }) { Text(if (log) "Hide discovery replies" else "Discovery replies") }
        if (log) ReportText(link.transcript)
    }
    if (link.saved.isNotBlank() && link.report.isBlank()) {
        SectionLabel("Last saved discovery")
        ReportText(link.saved)
    }
}

@Composable
internal fun ResearchPage(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    val diagnostics = link.diagnostics
    Note("Signal meanings are unverified. Nothing here changes the dashboard.")
    SectionLabel("Blocks")
    TestRow("Blocks and references", "Choose manufacturer blocks and synchronized references") { go.open(DiagnosticPage.Blocks) }
    SectionLabel("Research drive")
    FullCaptureSetting(link, !link.scanning)
    if (!diagnostics.fullHyundai) {
        if (link.eon) {
            ToggleRow("Compare Hyundai readings on diagnostic drives", diagnostics.compareEon,
                !link.scanning, diagnostics::toggleComparison)
            if (diagnostics.compareEon) Text("Comparison reads up to three reference PIDs together and retries rejected groups individually.")
        } else Text("Trip comparison requires a matching Eon calibration.")
    }
    if (diagnostics.fullHyundai || link.eon && diagnostics.compareEon)
        Button(enabled = ready, onClick = { go.choose(TestAction.ResearchDrive, null) }) { Text("Record research drive") }
    SectionLabel("Parked surveys")
    TestRow("Full survey", "Standard and Hyundai commands in one private archive. Includes ECU identifiers") {
        go.choose(TestAction.Experiment, Experiment.All)
    }
    TestRow("Record with markers", "Compare 10 Hyundai blocks with standard readings") { go.choose(TestAction.Markers, null) }
    TestRow("Eon comparison", Experiment.Compare.description) { go.choose(TestAction.Experiment, Experiment.Compare) }
    TestRow("Engine and emissions") { go.open(DiagnosticPage.Engine) }
    TestRow("Other modules") { go.open(DiagnosticPage.Modules) }
    SectionLabel("Evidence and definitions")
    TestRow("Research review", "Replay recordings, review evidence and export a research ZIP") { go.open(DiagnosticPage.Review) }
    TestRow("Vehicle files", "See which cars are covered, or import a file for another one") { go.open(DiagnosticPage.Files) }
    TestRow("Vehicle knowledge", "Import reviewed JSON, inspect confidence and restore versions") { go.open(DiagnosticPage.Knowledge) }
    TestRow("Research targets", "Unverified signals and source credits") { go.open(DiagnosticPage.Targets) }
    val trips = link.sessions.filter { it.startsWith("Eon-") && isTrip(it) }
    if (trips.isNotEmpty()) {
        SectionLabel("Experimental fuel models")
        var trip by rememberSaveable(trips.first()) { mutableStateOf(trips.first()) }
        var choosing by remember { mutableStateOf(false) }
        TestRow(stamp(trip), "Choose a recording", choosing) { choosing = !choosing }
        if (choosing) trips.forEach { name ->
            TextButton(onClick = { trip = name; choosing = false }) { Text(stamp(name)) }
        }
        link.exportParts(trip).firstOrNull()?.let { FuelReview(it) }
    }
}

@Composable
internal fun BlocksPage(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    val diagnostics = link.diagnostics
    if (!link.eon) Text("Block testing requires the matching Eon calibration. Standard polling optimization is available for other supported vehicles.")
    else {
        val plan = diagnostics.researchPlan
        SectionLabel("Manufacturer blocks")
        Text(if (diagnostics.fullHyundai) "Selections below apply to parked tests only. Trips capture all ten blocks." else "Selections apply to this parked test and comparison drives until the app restarts.")
        for (id in activeBlocks) {
            val on = id in plan.blocks
            val label = when (id) {
                "2101" -> "Engine equivalents"
                "2102" -> "Injection candidates"
                "2104" -> "Accessory state candidate"
                else -> "Unmapped payload"
            }
            ToggleRow("$id · $label", on, !on || plan.blocks.size > 1) {
                diagnostics.researchPlan = plan.copy(blocks = if (it) plan.blocks + id else plan.blocks - id)
            }
        }
        SectionLabel("Standard references")
        Text("Leave all off for automatic pairing. Parked tests measure before and after each block. Trips rotate references as capacity allows.")
        for (id in referenceChoices.filter { it.drop(2).toInt(16) in link.targets }) {
            ToggleRow(id + " · " + measurements.getValue(id).label, id in plan.references, true) {
                diagnostics.researchPlan = plan.copy(references = if (it) plan.references + id else plan.references - id)
            }
        }
        TextButton(onClick = { diagnostics.researchPlan = ResearchPlan(activeBlocks, emptyList()) }) { Text("Restore automatic selection") }
        Button(onClick = { go.choose(TestAction.Blocks, null) }, enabled = ready && 12 in link.targets && 13 in link.targets) {
            Text("Benchmark selected blocks")
        }
    }
    LastBenchmark(link, go)
}

@Composable
internal fun ExperimentList(modules: Boolean, go: DiagnosticActions) {
    val other = setOf(Experiment.Cluster, Experiment.Body, Experiment.Climate, Experiment.Steering, Experiment.Brakes)
    Experiment.entries.filter { it != Experiment.All && it != Experiment.Compare && (it in other) == modules }.forEach { test ->
        TestRow(test.title, test.description) { go.choose(TestAction.Experiment, test) }
    }
}

@Composable
internal fun ResearchTargets() {
    Text("Experimental fields may have different meanings on this ECU.")
    researchTargets.forEach { (name, detail) -> SectionLabel(name); Text(detail) }
    Text("Adapted from OBDb Hyundai-i10 · CC BY-SA 4.0\nhttps://github.com/OBDb/Hyundai-i10")
}

@Composable
private fun LastBenchmark(link: AdapterLink, go: DiagnosticActions) {
    if (link.diagnostics.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { go.open(DiagnosticPage.Benchmark) }
}

@Composable
internal fun BenchmarkPage(link: AdapterLink) {
    val report = link.diagnostics.lastBenchmark
    if (report.isBlank()) Text("No completed timing test yet.")
    else {
        val file = report.lineSequence().first()
        Text(sessionTitle(file), style = MaterialTheme.typography.titleMedium)
        Note("Last completed · " + stamp(file))
        ReportText(report)
    }
}

@Composable
internal fun PollingPage(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    if (link.lastPreview.isNotBlank()) {
        SectionLabel("Last live preview")
        Text(link.lastPreview, style = MaterialTheme.typography.bodySmall)
    }
    SectionLabel("Adaptive polling")
    val session = link.tuning
    if (ready && session != null && 12 in link.targets && 13 in link.targets) {
        Text(session.tune?.summary ?: "Automatic grouping · up to three PIDs")
        Note(if (session.pair.key == null) "No verified VIN · connection only" else "Local vehicle and adapter pairing")
        TestRow("Verify polling", "30 seconds · readings per second and longest gaps") { go.choose(TestAction.Verify, null) }
        TestRow("Optimize polling", "Test 2–3 PIDs, response count, addressing and adapter timing") { go.choose(TestAction.Optimize, null) }
        if (session.tune != null) {
            TestRow("Test longer groups", "Optional · 4–6 PIDs can stall some adapters") { go.choose(TestAction.LongGroups, null) }
            TextButton(onClick = link::forgetTuning) { Text("Restore default polling") }
        }
    } else Text(if (ready) "Individual requests · optimization needs one CAN ECU with headers, RPM and speed."
        else "Connect to verify or optimize the polling for this vehicle and scanner.")
    SectionLabel("Timing tests")
    TestRow("Polling tests", "Benchmark polling and run an optional extended ECU survey") { go.open(DiagnosticPage.PollingTests) }
    TestRow("Sampling benchmark", "RPM and paired readings · up to 30 seconds") { go.choose(TestAction.Benchmark, null) }
    TestRow("Blocks and references", "Time manufacturer blocks. Opens ECU research selections") { go.open(DiagnosticPage.Blocks) }
    LastBenchmark(link, go)
}

@Composable
internal fun PollingTestsPage(link: AdapterLink, ready: Boolean, selected: MutableIntState, go: DiagnosticActions) {
    val small = MaterialTheme.typography.bodySmall
    val suite = labTests(selected.intValue)
    val sixOnly = 1 shl LabTest.Six.ordinal
    Text("Parked only · single ECU · 11-bit CAN", style = MaterialTheme.typography.titleMedium)
    Text("Every run includes a standard RPM baseline. Each command trial lasts 8 seconds. Each mixed trial lasts $MIXED_SECONDS seconds.", style = small)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { selected.intValue = standardTests }) { Text("Standard tests") }
        TextButton(onClick = { selected.intValue = 0 }) { Text("Baseline only") }
    }
    for (option in LabTest.entries) {
        ToggleRow(option.title, option in suite, !link.pendingStart) {
            selected.intValue = when {
                option == LabTest.Six -> if (selected.intValue == sixOnly) 0 else sixOnly
                else -> (selected.intValue and standardTests) xor (1 shl option.ordinal)
            }
        }
        Text(option.detail, style = small, color = colors.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
    if (LabTest.Survey in suite) Text("Allow several extra minutes for the survey. The raw export may include VIN and serial numbers.", style = small)
    Button(onClick = { go.choose(TestAction.PollingTests, null) }, enabled = ready && 12 in link.targets && 13 in link.targets,
        modifier = Modifier.fillMaxWidth()) { Text("Run tests · " + labDuration(suite)) }
    if (ready && (12 !in link.targets || 13 !in link.targets)) Text("Speed and RPM must be advertised.")
    Text("Keep this screen open. Results and raw replies are saved in Diagnostic history. Select all files to export the ZIP.", style = small)
    LastBenchmark(link, go)
}

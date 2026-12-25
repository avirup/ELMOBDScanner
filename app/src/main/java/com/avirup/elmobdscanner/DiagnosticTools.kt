package com.avirup.elmobdscanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CapabilitiesPage(link: AdapterLink, go: DiagnosticActions) {
    val match = link.match
    if (match != null) {
        InfoRow("Vehicle", link.identityLabel())
        InfoRow("Protocol", link.protocol.ifBlank { "Unknown" })
        link.tuning?.pair?.calibration?.let { InfoRow("Calibration", it) }
        link.vehicles.vehicle?.let { InfoRow("Vehicle file", it.file.name) }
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
    SectionLabel("Parked surveys")
    Note("For any car. Only what the car advertises is requested.")
    for (action in listOf(TestAction.ReadingSurvey, TestAction.EmissionsSurvey, TestAction.IdentitySurvey))
        action.survey?.let { TestRow(it.title, it.detail) { go.choose(action) } }
    SectionLabel("ECU discovery")
    Discovery(link) { go.choose(TestAction.Rediscover) }
}

@Composable
private fun Discovery(link: AdapterLink, rediscover: () -> Unit) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        if (it != null) link.exportScan(it)
    }
    Button(onClick = rediscover) { Text("Rediscover ECU") }
    if (link.saved.isNotBlank() && !link.scanning) {
        OutlinedButton(onClick = { save.launch(DISCOVERY_FILE) }) { Text("Export saved report") }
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
    Note("Signal meanings are unverified. Nothing here changes the dashboard.")
    VehicleChoice(link, ready, go)
    FileTests(link, go)
    TestRow("Blocks and references", "Block details, earlier replies and your own tests") { go.open(DiagnosticPage.Blocks) }
    SectionLabel("Evidence and vehicle files")
    TestRow("Research review", "Replay recordings, review evidence and export a research ZIP") { go.open(DiagnosticPage.Review) }
    TestRow("Vehicle files", "See which cars are covered, or import a file for another one") { go.open(DiagnosticPage.Files) }
    val trips = link.sessions.filter { isTrip(it) && !isPhoneTrip(it) }
    if (trips.isNotEmpty()) {
        SectionLabel("Experimental fuel estimate")
        var trip by rememberSaveable(trips.first()) { mutableStateOf(trips.first()) }
        var choosing by remember { mutableStateOf(false) }
        TestRow(stamp(trip), "Choose a recording", choosing) { choosing = !choosing }
        if (choosing) trips.forEach { name ->
            TextButton(onClick = { trip = name; choosing = false }) { Text(stamp(name)) }
        }
        var owners by remember { mutableStateOf(emptyMap<String, String>()) }
        LaunchedEffect(trip) {
            owners = withContext(Dispatchers.IO) { runCatching { link.sessionStore.owners() }.getOrDefault(emptyMap()) }
        }
        link.exportParts(trip).firstOrNull()?.let { FuelReview(it, link.garages.owner(owners[trip])) }
    }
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
        TestRow("Verify polling", "30 seconds · readings per second and longest gaps") { go.choose(TestAction.Verify) }
        TestRow("Optimize polling", "Test 2–3 PIDs, response count, addressing and adapter timing") { go.choose(TestAction.Optimize) }
        if (session.tune != null) {
            TestRow("Test longer groups", "Optional · 4–6 PIDs can stall some adapters") { go.choose(TestAction.LongGroups) }
            TextButton(onClick = link::forgetTuning) { Text("Restore default polling") }
        }
    } else Text(if (ready) "Individual requests · optimization needs one CAN ECU with headers, RPM and speed."
        else "Connect to verify or optimize the polling for this vehicle and scanner.")
    SectionLabel("Timing tests")
    TestRow("Polling tests", "Compare polling methods and adapter timing") { go.open(DiagnosticPage.PollingTests) }
    TestRow("Sampling benchmark", "RPM and paired readings · up to 30 seconds") { go.choose(TestAction.Benchmark) }
    TestRow("Blocks and references", "Read and time manufacturer blocks from a vehicle file") { go.open(DiagnosticPage.Blocks) }
    LastBenchmark(link, go)
}

@Composable
internal fun PollingTestsPage(link: AdapterLink, ready: Boolean, selected: MutableIntState, go: DiagnosticActions) {
    val small = MaterialTheme.typography.bodySmall
    val suite = labTests(selected.intValue)
    val vehicle = link.vehicles.vehicle
    val blocks = remember(vehicle, suite) { if (LabTest.Blocks in suite) LabBlocks.of(vehicle) else null }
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
    Button(onClick = { go.choose(TestAction.PollingTests) }, enabled = ready && 12 in link.targets && 13 in link.targets,
        modifier = Modifier.fillMaxWidth()) { Text("Run tests · " + labDuration(suite,blocks)) }
    if (ready && (12 !in link.targets || 13 !in link.targets)) Text("Speed and RPM must be advertised.")
    Text("Keep this screen open. Results and raw replies are saved in Diagnostic history. Select all files to export the ZIP.", style = small)
    LastBenchmark(link, go)
}

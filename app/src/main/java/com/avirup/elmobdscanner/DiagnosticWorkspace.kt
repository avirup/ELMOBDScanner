package com.avirup.elmobdscanner

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TestRow(title: String, note: String = "", expanded: Boolean? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 54.dp).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (note.isNotBlank()) Text(note, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Box(Modifier.rotate(when (expanded) { true -> -90f; false -> 90f; null -> 0f })) {
            ToolIcon(R.drawable.ic_chevron_right, when (expanded) { true -> "Collapse"; false -> "Expand"; null -> null },
                20, if (expanded == true) colors.primary else colors.onSurfaceVariant)
        }
    }
    HorizontalDivider()
}

@Composable
internal fun ReportText(value: String) {
    SelectionContainer {
        Column {
            value.chunked(2400).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
internal fun Results(link: AdapterLink, name: String) {
    var raw by rememberSaveable(name) { mutableStateOf(false) }
    val text by produceState("Loading…", name, raw) {
        value = withContext(Dispatchers.IO) { link.readReport(name, raw) }
    }
    Text(name, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { raw = !raw }) { Text(if (raw) "Show summary" else "Show raw CSV") }
    ReportText(text)
}

@Composable
private fun DiagnosticOverview(link: AdapterLink, open: (String) -> Unit, run: (String) -> Unit) {
    SectionLabel("Fault scan")
    Text("Park before scanning. Both scans read faults without clearing codes.",
        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { run("Before drive") }, modifier = Modifier.weight(1f)) { Text("Before drive") }
        OutlinedButton(onClick = { run("After drive") }, modifier = Modifier.weight(1f)) { Text("After drive") }
    }
    val snapshot = link.latestSnapshot
    val lines = remember(snapshot) { snapshot.lines() }
    if (snapshot.isNotEmpty()) {
        SectionLabel("Last saved scan")
        Text(lines.first(), style = MaterialTheme.typography.bodySmall)
        if (snapshot.contains("Stopped")) Text("Incomplete scan", color = colors.error)
        for ((code, label) in listOf("03" to "Stored", "07" to "Pending", "0A" to "Permanent")) {
            val results = lines.indices.filter { lines[it].startsWith("$code ·") }
                .mapNotNull { lines.getOrNull(it + 1) }
            InfoRow(label, results.joinToString(" · ").ifEmpty { "Not checked" })
        }
        TestRow("Readiness and MIL") { open("Readiness") }
        TestRow("Freeze frame and monitors") { open("Freeze frame") }
        TestRow("ECU identification") { open("Identification") }
    }
    TestRow("Scanner tools", "Discover supported parameters and check sampling rate") { open("Scanner tools") }
}

@Composable
private fun DiscoveryPanel(link: AdapterLink, run: (String) -> Unit) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        if (it != null) link.exportScan(it)
    }
    Button(onClick = { run("Rediscover") }) { Text("Rediscover ECU") }
    if (link.saved.isNotBlank() && !link.scanning) {
        OutlinedButton(onClick = { save.launch("Eon-discovery.txt") }) { Text("Export saved report") }
        Text("Opening Files disconnects Bluetooth.", style = MaterialTheme.typography.bodySmall)
        if (link.scanExportStatus.isNotBlank()) Text(link.scanExportStatus)
    }
    if (link.scanning) Text(link.status)
    if (link.report.isNotEmpty()) ReportText(link.report)
    var log by remember { mutableStateOf(false) }
    if (link.transcript.isNotEmpty()) {
        TextButton(onClick = { log = !log }) { Text(if (log) "Hide raw replies" else "Raw replies") }
        if (log) ReportText(link.transcript)
    }
    if (link.saved.isNotBlank()) {
        SectionLabel("Last saved discovery")
        ReportText(link.saved)
    }
}

@Composable
private fun ExperimentalOverview(open: (String) -> Unit, run: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolIcon(R.drawable.ic_flask_conical, tint = colors.primary)
        Text("ECU research", style = MaterialTheme.typography.headlineSmall)
    }
    Text("Parked tests only. Signal meanings are unverified.", color = colors.onSurfaceVariant)
    SectionLabel("Full survey")
    Text("Read standard and Hyundai commands into one private archive. Includes ECU identifiers.",
        color = colors.onSurfaceVariant)
    Button(onClick = { run(Experiment.All.title) }, modifier = Modifier.fillMaxWidth()) {
        Text("Run full survey")
    }
    SectionLabel("Continuous test")
    TestRow("Record with markers", "Compare 10 Hyundai blocks with standard readings") { run("Parked recording") }
    SectionLabel("Individual tests")
    TestRow("Eon comparison", Experiment.Compare.description) { run(Experiment.Compare.title) }
    TestRow("Engine and emissions") { open("Engine and emissions") }
    TestRow("Other modules") { open("Other modules") }
    TestRow("Research targets", "Unverified signals and source credits") { open("Research targets") }
}

@Composable
private fun MarkerPad(link: AdapterLink) {
    var custom by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    val signals = link.window.signals
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for ((id, unit) in listOf("010C" to "rpm", "0142" to "V", "0105" to "°C")) {
            val n = signals[id]?.current?.toDoubleOrNull()
            Text((n?.let { "%.2f".format(java.util.Locale.US, it).trimEnd('0').trimEnd('.') } ?: "—") + " $unit",
                style = MaterialTheme.typography.titleLarge)
        }
    }
    SectionLabel("Mark an event")
    for (label in listOf("AC", "Headlights", "Blower", "Clutch", "Brake")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            val states = if (label == "Clutch" || label == "Brake") listOf("Down", "Up") else listOf("On", "Off")
            for (state in states) OutlinedButton(enabled = !link.stopping,
                onClick = { link.mark("$label $state") }, shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(8.dp), modifier = Modifier.width(82.dp).heightIn(min = 48.dp)) {
                Text(state)
            }
        }
    }
    TextButton(onClick = { editing = true }) { Text("Custom marker") }
    if (editing) AlertDialog(onDismissRequest = { editing = false }, title = { Text("Event label") },
        text = { OutlinedTextField(custom, { custom = cleanLabel(it) }, singleLine = true) },
        confirmButton = { TextButton(enabled = custom.isNotBlank(), onClick = {
            link.mark(custom.trim()); editing = false
        }) { Text("Mark now") } })
    SectionLabel("Latest markers")
    link.markers.forEach {
        InfoRow(it.name, "%.1f s".format(it.sessionMs / 1000.0))
    }
}

private fun cleanLabel(text: String) = text.filter { it.isLetterOrDigit() || it in " -_" }.take(36)

@Composable
private fun ColumnScope.RunningTest(link: AdapterLink) {
    RecordingClock(link, link.markedTest)
    Text(link.taskTitle, style = MaterialTheme.typography.headlineSmall)
    Text("${link.requestCount} requests · ${link.status}", color = colors.onSurfaceVariant)
    if (!link.markedTest) LinearProgressIndicator(Modifier.fillMaxWidth())
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (link.markedTest) MarkerPad(link)
        else {
            SectionLabel("Recent replies")
            for (tx in link.window.raw.take(10)) {
                InfoRow(tx.command, tx.samples.firstOrNull()?.quality.orEmpty() + " · ${tx.endMs-tx.startMs} ms")
            }
        }
    }
    OutlinedButton(onClick = link::stopRecording, enabled = !link.stopping,
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(if (link.stopping) "Finishing…" else "Stop and save", color = colors.error)
    }
}

@Composable
internal fun DiagnosticWorkspace(link: AdapterLink, screen: String, home: () -> Unit, recordings: () -> Unit) {
    val experimental = screen == "Experimental"
    val sixOnly = 1 shl LabTest.Six.ordinal
    val standardTests = ((1 shl LabTest.entries.size)-1) and sixOnly.inv()
    var selectedTests by rememberSaveable { mutableIntStateOf(standardTests) }
    val suite = LabTest.entries.filter { selectedTests and (1 shl it.ordinal) != 0 }.toSet()
    var panel by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf("") }
    var condition by rememberSaveable { mutableStateOf("") }
    val ready = link.ecuResponding && link.active && !link.scanning && link.targets.isNotEmpty()
    val run: (String) -> Unit = { chosen = it }
    val open: (String) -> Unit = { panel = it }
    fun back() {
        when {
            panel in setOf("Discovery","Benchmark results","Polling tests") -> panel = "Scanner tools"
            panel.isNotEmpty() -> panel = ""
            else -> home()
        }
    }
    BackHandler(panel.isNotEmpty()) { back() }
    Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { ToolIcon(R.drawable.ic_arrow_left, "Back") }
        Text(if (link.recording || link.pendingStart) screen else panel.ifEmpty { screen },
            Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        if (!link.recording && !link.pendingStart && !link.scanning)
            IconButton(onClick = recordings) { ToolIcon(R.drawable.ic_files, "Test history") }
    }
    HorizontalDivider()
    if (link.pendingStart) Text("Waiting for scanner…")
    else if (link.recording) Column(Modifier.fillMaxSize().padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { RunningTest(link) }
    else key(panel) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!ready) Text(if (link.scanning) link.status else link.failure ?: "Connect from Home to run tests.",
                color = colors.onSurfaceVariant)
            when (panel) {
                "Scanner tools" -> {
                    TestRow("ECU discovery", "Protocol, supported parameters and raw replies") { open("Discovery") }
                    TestRow("Polling tests", "Benchmark polling and run an optional extended ECU survey") { open("Polling tests") }
                    TestRow("Sampling benchmark", "RPM and paired readings · up to 30 seconds") { run("Benchmark") }
                    if (link.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { open("Benchmark results") }
                }
                "Polling tests" -> {
                    val small = MaterialTheme.typography.bodySmall
                    Text("Parked only · single ECU · 11-bit CAN", style = MaterialTheme.typography.titleMedium)
                    Text("Every run includes a standard RPM baseline. Each command trial lasts 8 seconds. Each mixed trial lasts $MIXED_SECONDS seconds.",style=small)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(onClick={ selectedTests = standardTests }) { Text("Standard tests") }
                        TextButton(onClick={ selectedTests = 0 }) { Text("Baseline only") }
                    }
                    for (option in LabTest.entries) {
                        ToggleRow(option.title, option in suite, !link.pendingStart) {
                            selectedTests = when {
                                option == LabTest.Six -> if (selectedTests == sixOnly) 0 else sixOnly
                                else -> (selectedTests and standardTests) xor (1 shl option.ordinal)
                            }
                        }
                        Text(option.detail, style=small, color=colors.onSurfaceVariant)
                        HorizontalDivider(Modifier.padding(top=8.dp))
                    }
                    val mixed = suite.count { it==LabTest.Trim || it==LabTest.Schedule }
                    val trials = 1 + (if (LabTest.Count in suite) 1 else 0) +
                        (if (LabTest.Group in suite) (if (LabTest.Count in suite) 4 else 3) else 0) + (if (LabTest.Six in suite) 1 else 0) +
                        (if (LabTest.Blocks in suite) 4 else 0) + (if (LabTest.Timing in suite) 6 else 0)
                    val length = trials*8 + (if (mixed>0) (mixed+1)*MIXED_SECONDS else 0)
                    if (LabTest.Survey in suite) Text("Allow several extra minutes for the survey. The raw export may include VIN and serial numbers.", style=small)
                    Button(onClick={ run("Polling tests") }, enabled=ready && 12 in link.targets && 13 in link.targets,
                        modifier=Modifier.fillMaxWidth()) { Text("Run tests · ${length/60}m ${length%60}s" + if (LabTest.Survey in suite) " + survey" else "") }
                    if (ready && (12 !in link.targets || 13 !in link.targets)) Text("Speed and RPM must be advertised.")
                    Text("Keep this screen open. Results and raw replies are saved under Recordings → Tests. Select all files to export the ZIP.",style=small)
                    if (link.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { open("Benchmark results") }
                }
                "Discovery" -> DiscoveryPanel(link, run)
                "Benchmark results" -> ReportText(link.lastBenchmark)
                "Research targets" -> {
                    Text("Experimental fields may have different meanings on this ECU.")
                    researchTargets.forEach { (name, detail) -> SectionLabel(name); Text(detail) }
                    Text("Adapted from OBDb Hyundai-i10 · CC BY-SA 4.0\nhttps://github.com/OBDb/Hyundai-i10")
                }
                "Other modules", "Engine and emissions" -> {
                    val modules = setOf(Experiment.Cluster, Experiment.Body, Experiment.Climate,
                        Experiment.Steering, Experiment.Brakes)
                    Experiment.entries.filter { it != Experiment.All && it != Experiment.Compare &&
                        ((it in modules) == (panel == "Other modules")) }.forEach { test ->
                        TestRow(test.title, test.description) { run(test.title) }
                    }
                }
                "Readiness", "Freeze frame", "Identification" -> {
                    val prefix = when (panel) {
                        "Readiness" -> listOf("0101")
                        "Freeze frame" -> listOf("02", "06")
                        else -> listOf("09")
                    }
                    val rows = link.latestSnapshot.split("\n\n").drop(1)
                        .filter { row -> prefix.any { row.startsWith(it) } }
                    ReportText(rows.joinToString("\n\n").ifEmpty { "Not captured. Run a before drive scan." })
                }
                else -> {
                    if (link.taskScreen == screen && link.requestCount > 0 && link.active)
                        Text(link.status, color = colors.primary)
                    if (experimental) ExperimentalOverview(open, run) else DiagnosticOverview(link, open, run)
                    TestRow("Recordings", "Review and export saved tests", action = recordings)
                }
            }
        }
    }
    if (chosen.isNotEmpty()) {
        val test = Experiment.entries.find { it.title == chosen }
        AlertDialog(onDismissRequest = { chosen = "" }, title = { Text(chosen) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!ready) Text("Connect to the ECU from Home first.")
                else {
                    Text("Park outdoors in neutral with the parking brake set. Keep the ignition on and stay parked until the test ends.")
                    if (experimental) {
                        Text(test?.description ?: "Record raw Hyundai blocks and timestamped events until stopped.")
                        Text("Experimental readings are unverified. Files can include private identifiers.")
                        OutlinedTextField(condition, { condition = cleanLabel(it) },
                            label = { Text("Test condition (optional)") }, singleLine = true)
                    } else if (chosen == "Polling tests") {
                        Text("Keep the engine idling outdoors. Stop before moving. Leave the app in the foreground. Test settings are temporary. Reconnect after any interruption.")
                        Text(if (LabTest.Survey in suite) "The survey checks the Eon calibration first. Raw exports may include VIN, serial numbers and calibration ID."
                            else "The export contains raw ECU replies and may include the calibration ID.")
                    } else if (chosen == "Before drive") Text("Includes VIN and calibration data where available.")
                }
            }
        }, confirmButton = {
            if (ready) TextButton(onClick = {
                when (chosen) {
                    "Before drive" -> link.startSnapshot(true)
                    "After drive" -> link.startSnapshot(false)
                    "Benchmark" -> link.startBenchmark()
                    "Polling tests" -> link.startLab(suite)
                    "Rediscover" -> link.rediscover()
                    "Parked recording" -> link.startMarked(condition.trim())
                    else -> test?.let { link.startHyundai(it, condition.trim()) }
                }
                if (chosen == "Polling tests") panel = "Benchmark results"
                else if (chosen != "Rediscover") panel = ""
                chosen = ""
            }) { Text("Parked · Start") }
        }, dismissButton = { TextButton(onClick = { chosen = "" }) { Text("Close") } })
    }
}

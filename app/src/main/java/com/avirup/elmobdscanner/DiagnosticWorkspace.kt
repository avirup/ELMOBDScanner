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
    if (!raw && listOf("-before.csv", "-after.csv", "-faults.csv").any { name.endsWith(it) }) {
        if (text == "Loading…" || !text.startsWith(name)) {
            Text(text)
            TextButton(onClick = { raw = true }) { Text("Preview raw CSV") }
            return
        }
        val lines = remember(text) { text.lines() }
        if (text.contains("Stopped")) Text("Incomplete scan", color = colors.error)
        for ((code, label) in listOf("03" to "Stored", "07" to "Pending", "0A" to "Permanent")) {
            val values = lines.indices.filter { lines[it].startsWith("$code ·") }.mapNotNull { lines.getOrNull(it+1) }
            InfoRow(label, values.joinToString(" · ").ifEmpty { "Not checked" })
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

@Composable
private fun DiagnosticOverview(link: AdapterLink, open: (String) -> Unit, run: (String) -> Unit,
                               review: (String, Boolean) -> Unit) {
    val cycle = link.diagnostics.cycle
    val ready = link.active && link.ecuResponding && !link.scanning && 13 in link.targets
    val next = cycle?.files?.size ?: 0
    val steps = listOf("Before drive", "Record drive", "After drive")
    val hints = listOf("Check vehicle identity, faults and available readings.",
        "Start while parked. Stop and save here when the drive ends.",
        "Park and scan again to compare faults, readiness and voltage.")
    SectionLabel("Diagnostic drive")
    if (ready) {
        Text(link.selected?.label.orEmpty() + " · " + link.protocol, style = MaterialTheme.typography.bodySmall)
        Text("${link.targets.size} readings · " + when {
            link.diagnostics.fullHyundai -> "Full Hyundai capture"
            link.eon && link.diagnostics.compareEon -> "Hyundai comparison"
            else -> "Guided OBD"
        }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    } else if (link.ecuResponding) Text("A speed reading is required for parked scans.")
    steps.forEachIndexed { i, title ->
        val file = cycle?.files?.getOrNull(i)
        if (file != null) {
            TestRow(title, "Saved · " + stamp(file)) { review(file, false) }
        } else if (i == next) {
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Step ${i+1} of 3", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                Text(hints[i], style = MaterialTheme.typography.bodyMedium)
                if (i == 1 && cycle != null && cycle.additional.isNotEmpty())
                    Text("Additional PIDs · " + cycle.additional.keys.joinToString(), style = MaterialTheme.typography.bodySmall)
                Button(onClick = { run(title) }, enabled = ready && !link.managingFiles,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(title) }
            }
        } else InfoRow(title, "Waiting")
    }
    if (cycle?.complete == true) {
        Button(onClick = { review(cycle.after, true) }, enabled = !link.managingFiles,
            modifier = Modifier.fillMaxWidth()) { Text("Export diagnostic drive") }
    } else if (ready && link.tuning?.pair?.key == null) {
        Text("Keep this connection open for all three steps. Vehicle identity could not be verified.",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (cycle != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { run("Before drive") }, enabled = ready && !link.managingFiles) { Text("Start again") }
            var confirm by remember { mutableStateOf(false) }
            TextButton(onClick = { confirm = true }, enabled = !link.scanning) { Text("End sequence") }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                title = { Text("End this sequence?") }, text = { Text("All saved steps remain in Recordings.") },
                confirmButton = { TextButton(onClick = { link.diagnostics.resetCycle(); confirm = false }) { Text("End sequence") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
        }
    }
    SectionLabel("Scans and tools")
    TestRow("Fault scan", "Read codes, readiness and freeze frames without clearing faults") { run("Fault scan") }
    TestRow("Polling optimization", "Grouping, reference timing and research benchmarks") { open("Polling optimization") }
    TestRow("Scanner tools", "Discovery, raw replies and manual tests") { open("Scanner tools") }
    TestRow("Vehicle knowledge", "Import reviewed JSON, inspect confidence and restore versions") { open("Vehicle knowledge") }
    TestRow("Research review", "Replay recordings, review evidence and export a research ZIP") { open("Research review") }
    TestRow("ECU research", "Experimental surveys, modules and marked tests") { open("ECU research") }
    val snapshot = link.diagnostics.latestSnapshot
    if (snapshot.isNotEmpty() && snapshot.lineSequence().first() !in cycle?.files.orEmpty()) {
        val file = snapshot.lineSequence().first()
        SectionLabel("Last saved scan")
        if (snapshot.contains("Stopped")) Text("Incomplete scan", color = colors.error)
        TestRow(sessionTitle(file), stamp(file)) { review(file,false) }
    }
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
    if (link.saved.isNotBlank() && link.report.isBlank()) {
        SectionLabel("Last saved discovery")
        ReportText(link.saved)
    }
}

@Composable
private fun ExperimentalOverview(open: (String) -> Unit, run: (String) -> Unit) {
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
    val signals = link.diagnostics.window.signals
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
    if (link.liveSession) TextButton(enabled = !link.stopping, onClick = { link.mark("") }) {
        Text("Add marker · ${link.userMarkerCount}")
    }
    if (!link.markedTest) LinearProgressIndicator(Modifier.fillMaxWidth())
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        link.diagnostics.progress?.let {
            Text(it.headline(android.os.SystemClock.elapsedRealtime()))
            Text(it.details(), style = MaterialTheme.typography.bodySmall)
        }
        if (link.phoneStatus.isNotBlank()) Text(link.phoneStatus)
        if (link.quality.isNotBlank()) Text(link.quality)
        if (link.markedTest) MarkerPad(link)
        else {
            SectionLabel("Recent replies")
            for (tx in link.diagnostics.window.raw.take(10)) {
                InfoRow(tx.command, tx.samples.firstOrNull()?.quality.orEmpty() + " · ${tx.endMs-tx.startMs} ms")
            }
        }
    }
    OutlinedButton(onClick = link.diagnostics::stop, enabled = !link.stopping,
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(if (link.stopping) "Finishing…" else "Stop and save", color = colors.error)
    }
}

@Composable
internal fun DiagnosticWorkspace(link: AdapterLink, screen: String, home: () -> Unit, review: (String, Boolean) -> Unit,
                                 showDrive: () -> Unit) {
    var candidates by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var guided by rememberSaveable { mutableStateOf(false) }
    var gps by rememberSaveable { mutableStateOf(false) }
    var accel by rememberSaveable { mutableStateOf(false) }
    var gyro by rememberSaveable { mutableStateOf(false) }
    var locationDenied by rememberSaveable { mutableStateOf(false) }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        gps = it[android.Manifest.permission.ACCESS_FINE_LOCATION] == true
        locationDenied = !gps
    }
    fun startDrive() = link.diagnostics.startDiagnosticDrive(guided, DiagnosticStreams(gps, accel, gyro))
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        startDrive()
    }
    LaunchedEffect(link.liveSession) { if (link.liveSession && !link.diagnostics.active) showDrive() }
    val sixOnly = 1 shl LabTest.Six.ordinal
    val standardTests = ((1 shl LabTest.entries.size)-1) and sixOnly.inv()
    var selectedTests by rememberSaveable { mutableIntStateOf(standardTests) }
    val suite = LabTest.entries.filter { selectedTests and (1 shl it.ordinal) != 0 }.toSet()
    var panel by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf("") }
    var condition by rememberSaveable { mutableStateOf("") }
    val ready = link.ecuResponding && link.active && !link.scanning && link.targets.isNotEmpty()
    val run: (String) -> Unit = {
        gps = false
        accel = false
        gyro = false
        locationDenied = false
        chosen = it
    }
    val open: (String) -> Unit = { panel = it }
    fun back() {
        when {
            panel in setOf("Engine and emissions","Other modules","Research targets") -> panel = "ECU research"
            panel in setOf("Discovery","Capabilities","Benchmark results","Polling tests","Raw replies") -> panel = "Scanner tools"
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
            IconButton(onClick = { review("", false) }) { ToolIcon(R.drawable.ic_files, "Diagnostic history") }
    }
    HorizontalDivider()
    if (link.pendingStart) Text("Waiting for scanner…")
    else if (link.recording) Column(Modifier.fillMaxSize().padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { RunningTest(link) }
    else if (panel == "Raw replies") RawReplies(link.diagnostics.window, Modifier.fillMaxSize())
    else key(panel) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!ready) Text(if (link.scanning) link.status else link.failure ?: "Connect from Home to run tests.",
                color = colors.onSurfaceVariant)
            when (panel) {
                "Vehicle knowledge" -> KnowledgePanel(link)
                "Research review" -> ResearchReview(link) { open("Vehicle knowledge") }
                "Polling optimization" -> {
                    TestRow("Targeted experiments", "Choose blocks and standard references") { open("Targeted experiments") }
                    if (link.lastPreview.isNotBlank()) {
                        SectionLabel("Last live preview")
                        Text(link.lastPreview,style=MaterialTheme.typography.bodySmall)
                    }
                    SectionLabel("Adaptive polling")
                    val session = link.tuning
                    if (ready && session!=null && 12 in link.targets && 13 in link.targets) {
                        Text(session.tune?.summary ?: "Automatic grouping · up to three PIDs")
                        Text(if (session.pair.key==null) "No verified VIN · connection only"
                            else "Local vehicle and adapter pairing", style=MaterialTheme.typography.bodySmall)
                        TestRow("Verify polling", "30 seconds · readings per second and longest gaps") { run("Verify polling") }
                        TestRow("Optimize polling", "Test 2–3 PIDs, response count, addressing and adapter timing") { run("Optimize polling") }
                        if (session.tune!=null) {
                            TestRow("Test longer groups", "Optional · 4–6 PIDs can stall some adapters") { run("Test longer groups") }
                            TextButton(onClick={ link.forgetTuning(); panel="" }) { Text("Restore default polling") }
                        }
                    } else if (ready) Text("Individual requests · optimization needs one CAN ECU with headers, RPM and speed.")
                    if (link.diagnostics.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { open("Benchmark results") }
                }
                "Scanner tools" -> {
                    TestRow("Raw replies", "Recent scanner traffic") { open("Raw replies") }
                    SectionLabel("Manual tests")
                    if (link.active) TestRow("Capabilities", "Vehicle, adapter and request history") { open("Capabilities") }
                    TestRow("ECU discovery", "Protocol, supported parameters and raw replies") { open("Discovery") }
                    TestRow("Polling tests", "Benchmark polling and run an optional extended ECU survey") { open("Polling tests") }
                    TestRow("Sampling benchmark", "RPM and paired readings · up to 30 seconds") { run("Benchmark") }
                    if (link.diagnostics.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { open("Benchmark results") }
                }
                "Capabilities" -> ReportText(link.capabilityReport())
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
                    Text("Keep this screen open. Results and raw replies are saved under Recordings → Diagnostics. Select all files to export the ZIP.",style=small)
                    if (link.diagnostics.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { open("Benchmark results") }
                }
                "Targeted experiments" -> {
                    FullCaptureSetting(link,!link.scanning)
                    if (link.eon) {
                        val plan = link.diagnostics.researchPlan
                        SectionLabel("Manufacturer blocks")
                        Text(if (link.diagnostics.fullHyundai) "Selections below apply to parked tests only. Trips capture all ten blocks." else "Selections apply to this parked test and comparison drives until the app restarts.")
                        for (id in activeBlocks) {
                            val on = id in plan.blocks
                            val label = when (id) {
                                "2101" -> "Engine equivalents"
                                "2102" -> "Injection candidates"
                                "2104" -> "Accessory state candidate"
                                else -> "Unmapped payload"
                            }
                            ToggleRow("$id · $label", on, !on || plan.blocks.size>1) {
                                link.diagnostics.researchPlan=plan.copy(blocks=if (it) plan.blocks+id else plan.blocks-id)
                            }
                        }
                        SectionLabel("Standard references")
                        Text("Leave all off for automatic pairing. Parked tests measure before and after each block. Trips rotate references as capacity allows.")
                        for (id in referenceChoices.filter { it.drop(2).toInt(16) in link.targets }) {
                            ToggleRow(id+" · "+measurements.getValue(id).label,id in plan.references,true) {
                                link.diagnostics.researchPlan=plan.copy(references=if (it) plan.references+id else plan.references-id)
                            }
                        }
                        TextButton(onClick={ link.diagnostics.researchPlan=ResearchPlan(activeBlocks,emptyList()) }) { Text("Restore automatic selection") }
                        Button(onClick={ run("Research benchmark") }, enabled=ready && 12 in link.targets && 13 in link.targets) {
                            Text("Benchmark selected blocks")
                        }
                    } else Text("Block testing requires the matching Eon calibration. Standard polling optimization is available for other supported vehicles.")
                    if (link.diagnostics.lastBenchmark.isNotBlank()) TestRow("Last benchmark") { open("Benchmark results") }
                }
                "ECU research" -> {
                    FullCaptureSetting(link,!link.scanning)
                    TestRow("Targeted experiments","Choose manufacturer blocks and synchronized references") { open("Targeted experiments") }
                    if (link.eon && !link.diagnostics.fullHyundai) ToggleRow("Compare Hyundai readings on diagnostic drives", link.diagnostics.compareEon,
                        !link.scanning, link.diagnostics::toggleComparison)
                    else if (!link.diagnostics.fullHyundai) Text("Trip comparison requires a matching Eon calibration.")
                    if (!link.diagnostics.fullHyundai && link.eon && link.diagnostics.compareEon) Text("Comparison reads up to three reference PIDs together and retries rejected groups individually.")
                    if (link.diagnostics.fullHyundai || link.eon && link.diagnostics.compareEon) {
                        Button(enabled = ready, onClick = { run("Record research drive") }) { Text("Record research drive") }
                    }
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
                    ExperimentalOverview(open, run)
                }
                "Discovery" -> DiscoveryPanel(link, run)
                "Benchmark results" -> ReportText(link.diagnostics.lastBenchmark)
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
                else -> {
                    if (link.taskScreen == screen && link.requestCount > 0 && !link.scanning)
                        Text(link.status, color = colors.primary)
                    DiagnosticOverview(link, open, run, review)
                }
            }
        }
    }
    if (chosen.isNotEmpty()) {
        val test = Experiment.entries.find { it.title == chosen }
        AlertDialog(onDismissRequest = { chosen = "" }, title = { Text(chosen) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!ready) Text("Connect to the ECU from Home first.")
                else if (chosen == "Record drive" || chosen == "Record research drive") {
                    Text("Start while parked. Dashboard and Live Data pause until you stop and save here or from the notification.")
                    if (chosen == "Record drive") {
                        Text("Guided drive · supported readings, adapter voltage and any additional readings verified before the drive.")
                    }
                    if (link.diagnostics.fullHyundai || link.eon && link.diagnostics.compareEon) {
                        val plan = link.diagnostics.researchPlan
                        if (link.diagnostics.fullHyundai) Text("Full Hyundai capture · ten blocks and automatic references.")
                        else {
                            Text("Blocks · " + plan.blocks.joinToString())
                            Text("References · " + plan.references.joinToString().ifEmpty { "automatic" })
                            val skipped = plan.references.filter { it.drop(2).toInt(16) !in link.targets }
                            if (skipped.isNotEmpty()) Text("Unsupported references skipped · " + skipped.joinToString())
                        }
                        Text("Protocol, calibration and RPM checks precede Hyundai reads. If identification fails, only standard readings continue.")
                    }
                    Text("Raw replies are saved locally and may contain identifiers. A lost connection ends this drive.")
                    SectionLabel("Optional phone data for this drive")
                    ToggleRow("GPS location", gps, true) {
                        if (it) location.launch(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION,
                            android.Manifest.permission.ACCESS_FINE_LOCATION))
                        else gps = false
                    }
                    if (locationDenied) Text("Precise location permission is required. GPS is off.", color = colors.error)
                    ToggleRow("Accelerometer · 100 Hz", accel, true) { accel = it }
                    ToggleRow("Gyroscope · 100 Hz", gyro, true) { gyro = it }
                } else {
                    if (chosen in setOf("Before drive", "After drive", "Fault scan") && 13 !in link.targets)
                        Text("A supported speed reading is required.")
                    Text("Park outdoors in neutral with the parking brake set. Keep the ignition on and stay parked until the test ends.")
                    if (chosen == "Benchmark") Text("Periodic speed checks use test time and are excluded from sample counts.")
                    if (test != null || chosen == "Parked recording") {
                        Text(test?.description ?: "Record raw Hyundai blocks and timestamped events until stopped.")
                        Text("Experimental readings are unverified. Files can include private identifiers.")
                        OutlinedTextField(condition, { condition = cleanLabel(it) },
                            label = { Text("Test condition (optional)") }, singleLine = true)
                    } else if (chosen == "Research benchmark") {
                        Text("Keep the engine idling outdoors. Raw replies and calibration are saved. No settings are promoted.\n" +
                            link.diagnostics.researchPlan.parkedScope(link.targets))
                    } else if (chosen == "Verify polling") {
                        Text("Idle outdoors for 30 seconds. This checks the current standard polling schedule with RPM, speed and MAP prioritized. Failed groups can fall back during the test.")
                    } else if (chosen in setOf("Optimize polling","Test longer groups")) {
                        Text("Keep the engine idling outdoors and the app open. Validated settings replace this pairing’s previous results. Reconnect if a request stalls.")
                        if (chosen=="Test longer groups") Text("Each candidate must pass two 30-second mixed runs. Skip this test if your adapter has already stalled on long requests.")
                        else Text("Allow several minutes including two 30-second mixed runs. Each timing trial restores defaults before the next one.")
                    } else if (chosen == "Polling tests") {
                        Text("Keep the engine idling outdoors. Stop before moving. Leave the app in the foreground. Test settings are temporary. Reconnect after any interruption.")
                        Text(if (LabTest.Survey in suite) "The survey checks the Eon calibration first. Raw exports may include VIN, serial numbers and calibration ID."
                            else "The export contains raw ECU replies and may include the calibration ID.")
                    } else if (chosen == "Before drive") {
                        Text("Reads faults, adapter details, VIN, calibration and advertised parameters. No codes are cleared.")
                        ToggleRow("Also check unadvertised standard PIDs", candidates, true) { candidates = it }
                        if (candidates) Text("Tests Mode 01 through PID 64 hex. Repeated valid replies can be logged during the diagnostic drive. Allow additional time.")
                        if (link.diagnostics.cycle != null) Text("A completed scan starts a new sequence. Existing files are kept.")
                    }
                }
            }
        }, confirmButton = {
            val needsSpeed = chosen in setOf("Before drive", "After drive", "Record drive", "Fault scan")
            if (ready && (!needsSpeed || 13 in link.targets)) TextButton(enabled = !link.managingFiles, onClick = {
                val admission: Admission? = when (chosen) {
                    "Record drive", "Record research drive" -> {
                        guided = chosen == "Record drive"
                        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            null
                        } else startDrive()
                    }
                    "Before drive" -> link.diagnostics.startSnapshot(true, candidates)
                    "After drive" -> link.diagnostics.startSnapshot(false)
                    "Fault scan" -> link.diagnostics.startSnapshot(false, standalone = true)
                    "Benchmark" -> link.diagnostics.startBenchmark()
                    "Research benchmark" -> link.diagnostics.startResearch()
                    "Verify polling" -> link.diagnostics.verifySchedule()
                    "Optimize polling", "Test longer groups" -> link.diagnostics.optimize(chosen=="Test longer groups")
                    "Polling tests" -> link.diagnostics.startLab(suite)
                    "Rediscover" -> link.diagnostics.rediscover()
                    "Parked recording" -> link.diagnostics.startMarked(condition.trim())
                    else -> test?.let { link.diagnostics.startHyundai(it, condition.trim()) }
                }
                if (admission !is Admission.Denied) {
                    if (chosen in setOf("Research benchmark","Polling tests","Optimize polling","Test longer groups","Verify polling","Benchmark"))
                        panel = "Benchmark results"
                    else if (chosen != "Rediscover") panel = ""
                }
                chosen = ""
            }) { Text("Parked · Start") }
        }, dismissButton = { TextButton(onClick = { chosen = "" }) { Text("Close") } })
    }
}

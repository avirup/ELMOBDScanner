package com.avirup.elmobdscanner

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
internal fun Note(value: String) =
    Text(value, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

// Actions shared by the Diagnostics pages. Choosing a test opens its confirmation.
internal class DiagnosticActions(
    val open: (DiagnosticPage) -> Unit,
    val choose: (TestAction, Experiment?) -> Unit,
    val review: (String, Boolean) -> Unit,
    val run: (TestDraft) -> Unit
)

@Composable
private fun Landing(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    if (ready) {
        Text(link.selected?.label.orEmpty() + " · " + link.protocol, style = MaterialTheme.typography.bodySmall)
        Note(link.identityLabel() + " · ${link.targets.size} readings")
    } else Note("Saved results stay available without a connection.")
    val cycle = link.diagnostics.cycle
    val unfinished = remember(cycle, link.sessions) { link.diagnostics.unfinished(link.sessions) }
    if (unfinished != null) {
        val matched = ready && unfinished == cycle
        SectionLabel("Continue investigation")
        Text("Guided session · " + stamp(unfinished.before), style = MaterialTheme.typography.titleMedium)
        Text(unfinished.missing)
        Note(when {
            matched -> "Matches the connected vehicle and scanner."
            ready -> "Saved with a different vehicle or scanner. Connect that pairing to continue."
            else -> "Connect the same vehicle and scanner to continue."
        })
        if (matched) Button(onClick = { go.open(DiagnosticPage.Vehicle) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Continue guided session") }
        else TextButton(onClick = { go.review(unfinished.files.last(), false) }) { Text("View last saved step") }
    }
    SectionLabel("Check the vehicle")
    TestRow("Quick fault scan", "Read codes, readiness and freeze frames without clearing faults") {
        go.open(DiagnosticPage.Vehicle)
        go.choose(TestAction.FaultScan, null)
    }
    TestRow("Vehicle diagnostics", "Guided check before, during and after a drive") { go.open(DiagnosticPage.Vehicle) }
    TestRow("Vehicle capabilities", "Identity, responding ECUs, supported readings and discovery") { go.open(DiagnosticPage.Capabilities) }
    SectionLabel("Tests and research")
    TestRow("Polling optimization", "Grouping, timing tests and default restoration") { go.open(DiagnosticPage.Polling) }
    TestRow("ECU research", "Manufacturer blocks, parked surveys, evidence and definitions") { go.open(DiagnosticPage.Research) }
    SectionLabel("Saved")
    TestRow("Diagnostic history", "Past sessions, partial results, comparisons and export") { go.review("", false) }
    LastScan(link, go)
}

@Composable
private fun OutcomeCard(link: AdapterLink, outcome: TestOutcome, go: DiagnosticActions) {
    Surface(Modifier.padding(bottom = 6.dp), shape = MaterialTheme.shapes.large, color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 12.dp)) {
            Text(outcome.title, style = MaterialTheme.typography.titleMedium)
            Text(outcome.end.title, color = if (outcome.end == TestEnd.Saved) colors.primary else colors.error)
            if (outcome.detail.isNotBlank()) Note(outcome.detail)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                outcome.file?.let { file ->
                    TextButton(onClick = { go.review(file, false) }) { Text("View results") }
                    TextButton(onClick = { go.review(file, true) }) { Text("Export") }
                }
                if (outcome.end != TestEnd.Saved && outcome.setup != null)
                    TextButton(onClick = {
                        outcome.setup.plan?.let { go.run(it.draft) } ?: go.choose(outcome.setup.action, outcome.setup.experiment)
                    }) { Text("Retry") }
                TextButton(onClick = link.diagnostics::dismissOutcome) { Text("Dismiss") }
            }
        }
    }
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

internal fun cleanLabel(text: String) = text.filter { it.isLetterOrDigit() || it in " -_" }.take(36)

// Readings and fault codes only. Identity replies show their status and stay in the saved file.
private val shownModes = setOf("01", "03", "07", "0A")
private fun Transaction.text(): String {
    val usable = samples.filter { it.quality == "valid" }
    return if (usable.isEmpty() || command.take(2) !in shownModes && command != "ATRV") samples.firstOrNull()?.quality.orEmpty()
        else usable.take(2).joinToString { (it.value.take(48) + " " + it.unit).trim() }
}

@Composable
private fun ColumnScope.RunningTest(link: AdapterLink) {
    RecordingClock(link, link.markedTest)
    Text(link.taskTitle, style = MaterialTheme.typography.headlineSmall)
    Text("${link.requestCount} requests · ${link.status}", color = colors.onSurfaceVariant)
    val replies = link.diagnostics.window.raw
    val last = replies.firstOrNull()
    val now = maxOf(clock(), last?.endMs ?: 0L)
    Note(last?.let { "Last reply · ${it.command} · ${(now - it.endMs) / 1000} s ago" } ?: "Waiting for the first reply")
    replies.firstOrNull { tx -> tx.samples.all { it.value.isEmpty() } }?.let {
        Note("Last missing reply · ${it.command} · ${it.samples.firstOrNull()?.quality ?: "No reading"}")
    }
    if (link.liveSession) TextButton(enabled = !link.stopping, onClick = { link.mark("") }) {
        Text("Add marker · ${link.userMarkerCount}")
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        link.diagnostics.progress?.let {
            Text(it.headline(SystemClock.elapsedRealtime()))
            Text(it.details(), style = MaterialTheme.typography.bodySmall)
        }
        if (link.phoneStatus.isNotBlank()) Text(link.phoneStatus)
        if (link.quality.isNotBlank()) Text(link.quality)
        if (link.markedTest) MarkerPad(link)
        else {
            SectionLabel("Recent replies")
            for (tx in replies.take(10)) InfoRow(tx.command, tx.text() + " · ${tx.endMs-tx.startMs} ms")
        }
    }
    OutlinedButton(onClick = link.diagnostics::stop, enabled = !link.stopping,
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(if (link.stopping) "Finishing…" else "Stop and save", color = colors.error)
    }
}

@Composable
internal fun DiagnosticWorkspace(link: AdapterLink, nav: DiagnosticNavigation, home: () -> Unit,
                                 review: (String, Boolean) -> Unit, showDrive: () -> Unit) {
    val diagnostics = link.diagnostics
    val busy = link.recording || link.pendingStart
    var action by rememberSaveable { mutableStateOf<TestAction?>(null) }
    var experiment by rememberSaveable { mutableStateOf<Experiment?>(null) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf<TestDraft?>(null) }
    val candidates = rememberSaveable { mutableStateOf(false) }
    val condition = rememberSaveable { mutableStateOf("") }
    val tests = rememberSaveable { mutableIntStateOf(standardTests) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(link.liveSession) { if (link.liveSession && !diagnostics.active) showDrive() }
    LaunchedEffect(busy) { if (!busy) leaving = false }
    val ready = link.ecuResponding && link.active && !link.scanning && link.targets.isNotEmpty()
    val go = DiagnosticActions(nav::open, { next, test ->
        experiment = test
        action = next
    }, review, { next ->
        draft = next
        action = TestAction.VehicleTest
    })
    fun back() {
        when {
            // Never leave a running test behind. A waiting start has sent nothing yet.
            link.recording -> leaving = !link.stopping
            link.pendingStart -> diagnostics.cancelPending()
            !nav.back() -> home()
        }
    }
    BackHandler { back() }
    Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { ToolIcon(R.drawable.ic_arrow_left, "Back") }
        Text((if (busy) DiagnosticPage.Overview else nav.page).title,
            Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        if (!busy && !link.scanning)
            IconButton(onClick = { review("", false) }) { ToolIcon(R.drawable.ic_files, "Diagnostic history") }
    }
    HorizontalDivider()
    val pages = rememberSaveableStateHolder()
    if (link.pendingStart) {
        Text("Waiting for scanner…", Modifier.padding(top = 14.dp))
        TextButton(onClick = diagnostics::cancelPending) { Text("Cancel") }
    } else if (link.recording) Column(Modifier.fillMaxSize().padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { RunningTest(link) }
    else if (nav.page == DiagnosticPage.RawReplies) RawReplies(diagnostics.window, Modifier.fillMaxSize())
    else pages.SaveableStateProvider(nav.page) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (nav.page != DiagnosticPage.Report) diagnostics.outcome?.let { OutcomeCard(link, it, go) }
            if (!ready) Text(if (link.scanning) link.status else link.failure ?: "Connect from Home to run tests.",
                color = colors.onSurfaceVariant)
            when (nav.page) {
                DiagnosticPage.Overview -> Landing(link, ready, go)
                DiagnosticPage.Vehicle -> VehicleDiagnostics(link, ready, go)
                DiagnosticPage.Report -> diagnostics.cycle?.takeIf { it.complete }?.let { cycle ->
                    GuidedReport(link, cycle.files) { review(it, false) }
                    Button(onClick = { review(cycle.after, true) }, enabled = !link.managingFiles,
                        modifier = Modifier.fillMaxWidth()) { Text("Export diagnostic drive") }
                } ?: Text("Open the saved report from Diagnostic history.")
                DiagnosticPage.Capabilities -> CapabilitiesPage(link, go)
                DiagnosticPage.Research -> ResearchPage(link, ready, go)
                DiagnosticPage.Blocks -> BlocksPage(link, ready, go)
                DiagnosticPage.EonTests -> EonTestsPage(link, ready, go)
                DiagnosticPage.EonBlocks -> EonBlocksPage(link, ready, go)
                DiagnosticPage.Engine -> ExperimentList(false, go)
                DiagnosticPage.Modules -> ExperimentList(true, go)
                DiagnosticPage.Targets -> ResearchTargets()
                DiagnosticPage.Review -> ResearchReview(link) { nav.open(DiagnosticPage.Knowledge) }
                DiagnosticPage.Knowledge -> KnowledgePanel(link)
                DiagnosticPage.Files -> VehicleFilesPanel(link, go)
                DiagnosticPage.Polling -> PollingPage(link, ready, go)
                DiagnosticPage.PollingTests -> PollingTestsPage(link, ready, tests, go)
                DiagnosticPage.Benchmark -> BenchmarkPage(link)
                DiagnosticPage.RawReplies -> Unit
            }
        }
    }
    action?.let { chosen ->
        Preflight(link, chosen, experiment, labTests(tests.intValue), draft, candidates, condition, close = { action = null }) {
            if (chosen.timed) nav.open(DiagnosticPage.Benchmark)
        }
    }
    if (leaving && link.recording) AlertDialog(onDismissRequest = { leaving = false },
        title = { Text("Stop " + link.taskTitle.lowercase() + "?") },
        text = { Text(if (diagnostics.endsItself)
            "The test is still running. Stopping now keeps the replies received so far as a partial result. The scanner disconnects afterwards, so reconnect before another test."
            else "Still recording. Stopping now saves this recording.") },
        confirmButton = { TextButton(onClick = {
            leaving = false
            diagnostics.stop()
        }) { Text(if (diagnostics.endsItself) "Stop and save partial results" else "Stop and save", color = colors.error) } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Stay") } })
}

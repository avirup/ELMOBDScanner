package com.avirup.elmobdscanner

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.rememberLazyListState
import android.content.Intent
import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val localStamp = DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm:ss").withZone(ZoneId.systemDefault())

private fun stamp(name: String): String = runCatching {
    val utc = name.substringAfter("Eon-").substringBefore("Z")
    localStamp.format(Instant.parse(utc.substringBefore('T') + "T" + utc.substringAfter('T').replace('-', ':') + "Z"))
}.getOrDefault(name)

private fun sessionTitle(name: String): String {
    if (name.endsWith("Z.csv")) return "Live recording"
    val suffix = name.removeSuffix(".csv").substringAfter("Z-")
    return Profile.entries.find { it.name == suffix }?.title
        ?: suffix.replace("hyundai-", "Experimental · ").replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
private fun DriveEvents(file: File) {
    var open by rememberSaveable(file.name) { mutableStateOf(false) }
    TestRow("Events and statistics",
        "Engine · voltage · AC and cooling fan", open) { open = !open }
    if (!open) return
    val report by produceState<Result<RecordedSeries>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { loadSeries(file, false) } }
    }
    val data = report?.getOrNull()
    if (data == null) {
        Text(if (report == null) "Reading recording…" else "Could not read recording.")
        return
    }
    data.summary.forEach { (label, result) -> InfoRow(label, result) }
    Text("ECU voltage dips are samples below 12.6 V while running. AC and radiator fan estimates use only covered 2104 intervals. Short cycles can be missed.",
        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    SectionLabel("Events · time from start")
    if (data.events.isEmpty()) Text("No events detected")
    data.events.forEach { e ->
        val sec = e.seconds.toInt()
        Text("%02d:%02d   %s".format(sec / 60, sec % 60, e.label), style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider()
}

@Composable
private fun TripDetails(name: String) {
    val context = LocalContext.current
    val metrics by produceState<List<Pair<String,String>>?>(null, name) {
        value = withContext(Dispatchers.IO) {
            runCatching { tripSummary(File(context.filesDir, "sessions/$name")) }.getOrDefault(emptyList())
        }
    }
    val data = metrics
    when {
        data == null -> Text("Reading trip…")
        data.isEmpty() -> Text("No valid engine readings for ECU 7E8.")
        else -> {
            val stats = data.toMap()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, metric) in listOf("Observed" to "Observed distance", "Duration" to "Duration", "Peak speed" to "Peak speed")) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Text(stats[metric] ?: "—", style = MaterialTheme.typography.titleLarge,
                            color = if (metric == "Observed distance") colors.primary else colors.onSurface)
                    }
                }
            }
            var expanded by rememberSaveable(name) { mutableStateOf(false) }
            TestRow("Trip measurements", listOfNotNull(stats["Speed source"], stats["Speed coverage"]?.plus(" coverage")).joinToString(" · "),
                expanded) { expanded = !expanded }
            if (!expanded) return
            data.forEach { (title, value) -> InfoRow(title, value) }
            Text("Only sampled intervals count. Gaps over 10 seconds for ECU speed or 3 seconds for GPS are excluded.",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DiscoveryArchive(link: AdapterLink) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        it?.let(link::exportScan)
    }
    Text("Includes scanner details. Opening Files disconnects Bluetooth.", style = MaterialTheme.typography.bodySmall)
    Action("Export discovery") { save.launch("Eon-discovery.txt") }
    Text(link.scanExportStatus)
    ReportText(link.saved)
}

internal data class Recording(val name: String, val parts: List<RecordingPart>,
                             val limited: List<RecordingPart>, val duration: String?) {
    val category = when {
        !isTrip(name) -> "Tests"
        name.endsWith("-Driving.csv") || name.endsWith("-Fuel.csv") -> "Drives"
        else -> "Logs"
    }
    val date = stamp(name).substringBefore(" · ")
    val time = stamp(name).substringAfter(" · ")
}

internal fun sizeLabel(bytes: Long) = when {
    bytes >= 1_000_000 -> "%.2f MB".format(bytes / 1e6)
    bytes >= 1000 -> "%.1f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HistoryScreen(link: AdapterLink, origin: String, garage: Garage, exit: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("recording-labels", 0) }
    var labels by remember { mutableStateOf(prefs.all) }
    fun title(name: String) = labels["title:$name"] as? String ?: sessionTitle(name)
    fun notes(name: String) = labels["notes:$name"] as? String ?: ""
    val sessions = link.sessions
    var revision by remember { mutableIntStateOf(0) }
    val records by produceState<List<Recording>?>(null, sessions, revision) {
        value = withContext(Dispatchers.IO) {
            sessions.filter(::isRecording).mapNotNull { name ->
                val parts = link.exportParts(name).map { RecordingPart(it) }
                val main = parts.firstOrNull() ?: return@mapNotNull null
                Recording(name, parts, link.exportParts(name, true).map { RecordingPart(it) },
                    durationLabel(main.file))
            }
        }
    }
    var selected by rememberSaveable { mutableStateOf("") }
    var tool by rememberSaveable { mutableStateOf("") }
    var exporting by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val tabs = listOf("All", "Drives", "Logs", "Tests")
    var filter by rememberSaveable { mutableIntStateOf(when (origin) {
        "Experimental", "Diagnostics" -> 3
        "Live data" -> if (link.profile == Profile.Engine || link.profile == Profile.Electrical) 2 else 1
        else -> 0
    }) }
    val scroll = key(filter, search) { rememberLazyListState() }
    fun back() {
        when {
            tool.isNotEmpty() -> tool = ""
            exporting -> exporting = false
            selected.isNotEmpty() -> selected = ""
            else -> exit()
        }
    }
    BackHandler { back() }
    Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { ToolIcon(R.drawable.ic_arrow_left, "Back") }
        Text(when {
            tool.isNotEmpty() -> tool
            exporting -> "Export"
            selected.isEmpty() -> "Recordings"
            selected == "Discovery" -> "ECU discovery"
            else -> "Recording"
        }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        if (tool.isEmpty() && selected.isEmpty()) {
            TextButton(onClick = { link.clearExportStatus(); tool = "Storage" }) { Text("Manage") }
        }
        if (tool.isEmpty() && !exporting && selected.isNotEmpty() && selected != "Discovery") {
            TextButton(onClick = { editing = true }) { Text("Edit") }
        }
    }
    HorizontalDivider()
    val all = records
    if (all == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (tool == "Storage") {
        StorageScreen(link, all, ::title) { deleted ->
            val editor = prefs.edit()
            deleted.forEach { editor.remove("title:$it").remove("notes:$it") }
            editor.apply()
            labels = prefs.all
            revision++
        }
        return
    }
    if (selected.isEmpty()) {
        val matches = all.filter {
            (filter == 0 || tabs[filter] == it.category) &&
                "${stamp(it.name)} ${title(it.name)} ${notes(it.name)} ${it.name}".contains(search.trim(), true)
        }
        val discovery = filter in listOf(0, 3) && link.saved.isNotBlank() && "ECU discovery".contains(search.trim(), true)
        TabRow(filter, containerColor = colors.background) {
            tabs.forEachIndexed { i, label ->
                Tab(filter == i, onClick = { filter = i }, text = { Text(label, style = MaterialTheme.typography.bodySmall) })
            }
        }
        OutlinedTextField(search, { search = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            label = { Text("Search date, name or notes") })
        LazyColumn(Modifier.fillMaxSize(), state = scroll) {
            if (discovery) item { TestRow("ECU discovery", "Latest saved scan") { selected = "Discovery" } }
            if (matches.isEmpty() && !discovery) item {
                SectionLabel(if (search.isBlank()) "No recordings in this category" else "No matching recordings")
            }
            matches.groupBy { it.date }.forEach { (day, group) ->
                item { SectionLabel(day) }
                items(group, key = { it.name }) { r ->
                    Row(Modifier.fillMaxWidth().combinedClickable(
                        onClick = { link.clearExportStatus(); selected = r.name },
                        onLongClick = { link.clearExportStatus(); selected = r.name; editing = true }
                    ).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToolIcon(when (r.category) {
                            "Drives" -> R.drawable.ic_route
                            "Tests" -> R.drawable.ic_flask_conical
                            else -> R.drawable.ic_activity
                        }, size = 21)
                        Column(Modifier.weight(1f)) {
                            Text(title(r.name), style = MaterialTheme.typography.titleMedium)
                            Text(listOfNotNull(r.time, r.duration).joinToString(" · "),
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(if (r.parts.size == 1) "1 file" else "${r.parts.size} files",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        ToolIcon(R.drawable.ic_chevron_right, size = 16)
                    }
                    HorizontalDivider()
                }
            }
        }
        return
    }
    if (selected == "Discovery") {
        Column(Modifier.verticalScroll(rememberScrollState())) { DiscoveryArchive(link) }
        return
    }
    val r = all.find { it.name == selected }
    if (r == null) {
        Text("Recording unavailable")
        return
    }
    val name = r.name
    if (tool.isNotEmpty()) {
        val options = all.associate { it.parts.first().file to (title(it.name) + " · " + stamp(it.name)) }
        RecordingCharts(r.parts.first().file, options, tool == "Compare")
        return
    }
    if (exporting) {
        RecordingExport(link, r, title(name))
        return
    }
    if (editing) {
        var label by rememberSaveable(name) { mutableStateOf(title(name)) }
        var note by rememberSaveable(name) { mutableStateOf(notes(name)) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("Edit recording") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(label, { label = it.take(100) }, label = { Text("Display name") }, singleLine = true)
                    OutlinedTextField(note, { note = it.take(4000) }, label = { Text("Driver notes") }, minLines = 3, maxLines = 7)
                    Text("Names and notes stay on this phone. Original files are unchanged.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = label.isNotBlank(), onClick = {
                    prefs.edit().putString("title:$name", label.trim()).putString("notes:$name", note.trim()).apply()
                    labels = prefs.all
                    editing = false
                }) { Text("Save") }
            }, dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } })
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false },
        title = { Text("Delete recording?") },
        text = { Text("Permanently delete “${title(name)}”, its notes and all associated files from this phone? Exported copies will remain.") },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                link.deleteRecording(name) { success ->
                    if (success) {
                        prefs.edit().remove("title:$name").remove("notes:$name").apply()
                        labels = prefs.all
                        if (selected == name) selected = ""
                    } else {
                        revision++
                        android.widget.Toast.makeText(context, "Could not delete all files", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }) { Text("Delete", color = colors.error) }
        }, dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title(name), style = MaterialTheme.typography.headlineSmall)
        Text(stamp(name), color = colors.onSurfaceVariant)
        if (title(name) != sessionTitle(name)) Text(sessionTitle(name))
        link.recordingResult(name)?.let { Text(it, color = colors.onSurfaceVariant) }
        if (isTrip(name)) TripDetails(name)
        else r.duration?.let { InfoRow("Recorded span", it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { tool = "Graphs" }, modifier = Modifier.weight(1f)) { Text("Graphs") }
            OutlinedButton(onClick = { tool = "Compare" }, modifier = Modifier.weight(1f)) { Text("Compare") }
        }
        if (r.parts.size == 1 && r.limited.isEmpty()) {
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
                if (uri != null) link.export(listOf(r.parts.first().file), uri)
            }
            OutlinedButton(enabled = !link.managingFiles, modifier = Modifier.fillMaxWidth(), onClick = {
                link.clearExportStatus()
                save.launch(name)
            }) { Text("Save CSV · ${sizeLabel(r.parts.first().bytes)}") }
            Text("May include vehicle identifiers. Opening Files disconnects Bluetooth.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (link.exportStatus.isNotBlank()) Text(link.exportStatus)
        } else TestRow("Export", "${r.parts.size} available · ${sizeLabel(r.parts.sumOf { it.bytes })}") {
            link.clearExportStatus()
            exporting = true
        }
        TestRow("Driver notes", notes(name).ifBlank { "Add a note" }) { editing = true }
        if (isTrip(name) || "-hyundai-Markers" in name) DriveEvents(r.parts.first().file)
        if (isTrip(name)) {
            FuelReview(r.parts.first().file)
            TripAnalysis(link, name, garage.factor)
            var raw by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { raw = !raw }) { Text(if (raw) "Hide raw CSV" else "Preview raw CSV") }
            if (raw) {
                val preview by produceState("Loading…", name) {
                    value = withContext(Dispatchers.IO) { link.readReport(name, true) }
                }
                ReportText(preview)
            }
        } else Results(link, name)
        TextButton(enabled = !link.managingFiles, onClick = { deleting = true }) {
            Text("Delete recording", color = colors.error)
        }
    }
}

@Composable
private fun RecordingExport(link: AdapterLink, recording: Recording, title: String) {
    var filtered by rememberSaveable { mutableStateOf(false) }
    val parts = if (filtered) recording.limited else recording.parts
    var chosen by rememberSaveable { mutableStateOf(arrayListOf(recording.name)) }
    val files = parts.map { it.file }.filter { it.name in chosen }
    val single = files.singleOrNull()
    val format = when {
        files.isEmpty() -> ""
        single == null -> "ZIP"
        else -> single.exportName.substringAfterLast('.').uppercase()
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { link.export(files, it) }
    }
    fun select(names: List<String>) {
        chosen = ArrayList(names)
        link.clearExportStatus()
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(stamp(recording.name), color = colors.onSurfaceVariant)
            if (recording.limited.isNotEmpty()) {
                ToggleRow("Omit VIN, serial and tester requests", filtered, !link.managingFiles) {
                    filtered = it
                    select(listOf(recording.name))
                }
                Text("Other replies and condition labels may still identify the vehicle.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Files", Modifier.weight(1f), color = colors.primary)
                TextButton(enabled = !link.managingFiles, onClick = { select(listOf(recording.name)) }) { Text("Main only") }
                if (parts.any { it.file.isMotionLog() }) TextButton(enabled = !link.managingFiles,
                    onClick = { select(parts.filterNot { it.file.isMotionLog() }.map { it.file.name }) }) { Text("No motion") }
                val all = files.size == parts.size
                TextButton(enabled = !link.managingFiles, onClick = {
                    select(if (all) emptyList() else parts.map { it.file.name })
                }) { Text(if (all) "Clear all" else "Select all") }
            }
            for (part in parts) {
                val name = part.file.name
                val checked = name in chosen
                Row(Modifier.fillMaxWidth().clickable(enabled = !link.managingFiles) {
                    select(if (checked) chosen - name else chosen + name)
                }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(part.description, style = MaterialTheme.typography.titleMedium)
                        Text(part.file.exportName.substringAfter("Z-"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(sizeLabel(part.bytes), style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
            InfoRow("${files.size} selected", sizeLabel(parts.filter { it.file in files }.sumOf { it.bytes }))
            if (files.any { it.extension == "gz" }) Text("On-device size · motion files expand to CSV for export", style = MaterialTheme.typography.bodySmall)
            else if (files.size > 1) Text("Size before compression", style = MaterialTheme.typography.bodySmall)
            Text("Files can include location or vehicle identifiers. Opening Files disconnects Bluetooth.",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (link.exportStatus.isNotBlank()) Text(link.exportStatus)
        Button(enabled = files.isNotEmpty() && !link.managingFiles, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            onClick = {
                val mime = when (format) {
                    "ZIP" -> "application/zip"
                    "TXT" -> "text/plain"
                    else -> "text/csv"
                }
                val suffix = if (filtered) "-filtered" else ""
                val filename = when {
                    single == null -> recording.name.removeSuffix(".csv") + suffix + ".zip"
                    single.name == recording.name -> single.nameWithoutExtension + suffix + ".csv"
                    else -> single.exportName
                }
                link.clearExportStatus()
                save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    putExtra(Intent.EXTRA_TITLE, filename)
                })
            }) {
            Text(when (files.size) {
                0 -> "Select a file"
                1 -> "Save $format"
                else -> "Save ZIP · ${files.size} files"
            })
        }
    }
}

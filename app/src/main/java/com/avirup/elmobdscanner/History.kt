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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun DriveEvents(file: File) {
    var open by rememberSaveable(file.name) { mutableStateOf(false) }
    TestRow("Events and statistics",
        "Engine and voltage", open) { open = !open }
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
    Text("ECU voltage dips are samples below 12.6 V while running.",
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
            runCatching { tripSummary(File(context.filesDir, "$RECORDINGS/$name")) }.getOrDefault(emptyList())
        }
    }
    val data = metrics
    when {
        data == null -> Text("Reading trip…")
        data.isEmpty() -> Text("Trip summary unavailable. Open Graphs to review individual signals.")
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

internal const val DISCOVERY_FILE = "OBD-discovery.txt"

@Composable
private fun DiscoveryArchive(link: AdapterLink) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        it?.let(link::exportScan)
    }
    Text("Includes scanner details. Opening Files disconnects Bluetooth.", style = MaterialTheme.typography.bodySmall)
    Action("Export discovery") { save.launch(DISCOVERY_FILE) }
    Text(link.scanExportStatus)
    ReportText(link.saved)
}

internal fun sizeLabel(bytes: Long) = when {
    bytes >= 1_000_000 -> "%.2f MB".format(bytes / 1e6)
    bytes >= 1000 -> "%.1f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HistoryScreen(link: AdapterLink, origin: String, garage: Garage,
                           initial: String, exportGroup: Boolean, exit: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("recording-labels", 0) }
    var labels by remember { mutableStateOf(prefs.all) }
    fun title(name: String) = labels["title:$name"] as? String ?: sessionTitle(name)
    fun notes(name: String) = labels["notes:$name"] as? String ?: ""
    val sessions = link.sessions
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    val records by produceState<RecordingIndex?>(null, sessions, revision) {
        value = withContext(Dispatchers.IO) {
            val tests = runCatching { link.sessionStore.diagnosticNames() }.getOrDefault(emptySet())
            RecordingIndex(sessions.filter(::isRecording).mapNotNull { name ->
                val parts = link.exportParts(name).map { RecordingPart(it) }
                val main = parts.firstOrNull() ?: return@mapNotNull null
                Recording(name, parts, link.exportParts(name, true).map { RecordingPart(it) },
                    durationLabel(main.file), name in tests)
            },runCatching { link.sessionStore.owners() }.getOrDefault(emptyMap()))
        }
    }
    var selected by rememberSaveable { mutableStateOf(initial) }
    var groupExport by rememberSaveable { mutableStateOf(exportGroup) }
    var tool by rememberSaveable { mutableStateOf("") }
    var exporting by rememberSaveable { mutableStateOf(exportGroup) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var assigning by rememberSaveable { mutableStateOf(false) }
    var allCars by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val tabs = listOf("All", "Drives", "Diagnostics")
    var filter by rememberSaveable { mutableIntStateOf(when (origin) {
        "Diagnostics" -> 2
        "Live data" -> 1
        else -> 0
    }) }
    val scroll = key(filter, search) { rememberLazyListState() }
    fun back() {
        when {
            tool.isNotEmpty() -> tool = ""
            exporting -> exporting = false
            selected.isNotEmpty() && initial.isNotEmpty() -> exit()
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
            selected.isEmpty() -> if (origin == "Diagnostics" && filter == 2) "Diagnostic history" else "Recordings"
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
    val index = records
    if (index == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val all = index.recordings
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
    fun owner(name: String) = link.garages.owner(index.owners[name])
    fun car(name: String) = owner(name)?.label ?: "Unassigned"
    if (selected.isEmpty()) {
        // Unassigned recordings are always listed, so none can seem lost.
        val several = link.garages.owner(garage.id) != null && all.any { r -> owner(r.name).let { it != null && it.id != garage.id } }
        val matches = index.rows(tabs[filter], search) {
            "${stamp(it.name)} ${title(it.name)} ${notes(it.name)} ${it.name} ${sessionTitle(it.name)} ${car(it.name)}"
        }.filter { r -> !several || allCars || owner(r.name).let { it == null || it.id == garage.id } }
        val discovery = filter in listOf(0, 2) && link.saved.isNotBlank() && "ECU discovery".contains(search.trim(), true)
        TabRow(filter, containerColor = colors.background) {
            tabs.forEachIndexed { i, label ->
                Tab(filter == i, onClick = { filter = i }, text = { Text(label, style = MaterialTheme.typography.bodySmall) })
            }
        }
        OutlinedTextField(search, { search = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            trailingIcon = { if (search.isNotEmpty()) TextButton(onClick = { search = "" }) { Text("Clear") } },
            label = { Text("Search date, name or notes") })
        if (several) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!allCars, onClick = { allCars = false }, label = { Text(garage.title) })
            FilterChip(allCars, onClick = { allCars = true }, label = { Text("All vehicles") })
        }
        LazyColumn(Modifier.fillMaxSize(), state = scroll) {

            if (matches.isEmpty() && !discovery) item {
                SectionLabel(if (search.isBlank()) "No recordings in this category" else "No matching recordings")
            }
            matches.groupBy { it.date }.forEach { (day, rows) ->
                item { SectionLabel(day) }
                items(rows, key = { it.name }) { r ->
                    val group = index.linked(r.name).takeIf { it.lastOrNull() == r }.orEmpty()
                    val drive = group.getOrNull(1) ?: r
                    val result = link.recordingResult(drive.name)
                    val incomplete = result?.let { text -> listOf("interrupt","partial","low storage","incomplete scan").any { text.contains(it,true) } } == true
                    Row(Modifier.fillMaxWidth().combinedClickable(
                        onClick = { link.clearExportStatus(); selected = r.name },
                        onLongClick = { link.clearExportStatus(); selected = r.name; editing = true }
                    ).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToolIcon(when (r.category) {
                            "Drives" -> R.drawable.ic_route
                            "Diagnostics" -> R.drawable.ic_scan_line
                            else -> R.drawable.ic_activity
                        }, size = 21)
                        Column(Modifier.weight(1f)) {
                            val heading = if (group.isNotEmpty() && title(r.name) == sessionTitle(r.name))
                                "Diagnostic drive" else title(r.name)
                            Text(heading, style = MaterialTheme.typography.titleMedium)
                            val details = listOfNotNull(drive.time, drive.duration, if (group.isNotEmpty()) "3 steps" else null,
                                if (drive.hasGps) "GPS" else null, if (drive.hasMotion) "Motion" else null,
                                if (owner(drive.name) == null) "Unassigned" else if (several && allCars) owner(drive.name)?.title else null)
                            Text(details.joinToString(" · "), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                            if (incomplete) Text("Partial recording", color = colors.error, style = MaterialTheme.typography.bodySmall)
                            val note = notes(r.name).ifBlank { notes(drive.name) }
                            if (note.isNotBlank()) Text(note, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text(sizeLabel(if (group.isEmpty()) r.bytes else group.sumOf { it.bytes }),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        ToolIcon(R.drawable.ic_chevron_right, size = 16)
                    }
                    HorizontalDivider()
                }
            }
            if (discovery) item { TestRow("ECU discovery", "Latest saved scan") { selected = "Discovery" } }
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
    val linked = index.linked(name)
    if (tool == "Diagnostic report") {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GuidedReport(link, linked.map { it.name }) { selected = it; tool = "" }
        }
        return
    }
    if (tool.isNotEmpty()) {
        val options = all.associate { it.parts.first().file to (title(it.name) + " · " + stamp(it.name)) }
        RecordingCharts(r.parts.first().file, options, tool == "Compare")
        return
    }
    if (exporting) {
        val group = groupExport && linked.isNotEmpty()
        RecordingExport(link, if (group) linked else listOf(r), if (group) "Diagnostic drive" else title(name))
        return
    }
    if (assigning) AlertDialog(onDismissRequest = { assigning = false }, title = { Text("Which vehicle was this?") },
        text = {
            Column {
                Text("The original files do not change.")
                VehicleList(link, Modifier.heightIn(max = 380.dp), chosen = index.owners[name].orEmpty()) { own, entry ->
                    val target = own ?: link.garages.garage.takeIf { it.chosen && it.file == entry?.id.orEmpty() && link.garages.owner(it.id) == null }
                        ?: link.garages.fresh(entry)
                    target.save()
                    assigning = false
                    val steps = linked.map { it.name }.ifEmpty { listOf(name) }
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { steps.forEach { link.sessionStore.assign(it, target.id) } }.isSuccess }
                        revision++
                        if (!saved) android.widget.Toast.makeText(context, "Could not save the vehicle", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { assigning = false }) { Text("Cancel") } })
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
        text = { Text("Permanently delete “${title(name)}”, its notes and associated files from this phone? " +
            if (linked.isEmpty()) "Exported copies will remain." else "The other two steps will remain as separate recordings.") },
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
    key(name) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (linked.isNotEmpty()) {
                SectionLabel("Diagnostic drive")
                TabRow(linked.indexOf(r), containerColor = colors.background) {
                    linked.forEachIndexed { i, step ->
                        Tab(selected = step == r, onClick = { selected = step.name; link.clearExportStatus() },
                            text = { Text(listOf("Before","Drive","After")[i]) })
                    }
                }
                TestRow("Diagnostic report", "Faults, readiness and drive totals from all three steps") { tool = "Diagnostic report" }
                OutlinedButton(onClick = {
                    groupExport = true
                    exporting = true
                    link.clearExportStatus()
                }, modifier = Modifier.fillMaxWidth()) { Text("Export all three steps") }
            }
            Text(title(name), style = MaterialTheme.typography.headlineSmall)
            Text(stamp(name), color = colors.onSurfaceVariant)
            if (title(name) != sessionTitle(name)) Text(sessionTitle(name))
            link.recordingResult(name)?.let { Text(it, color = colors.onSurfaceVariant) }
            val metadata by produceState<String?>(null,name) {
                value = withContext(Dispatchers.IO) { runCatching { link.sessionStore.describe(name) }.getOrNull() }
            }
            metadata?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (name in index.owners) TestRow("Vehicle", car(name) + if (owner(name) == null) " · choose one" else "") { assigning = true }
            if (isTrip(name)) TripDetails(name)
            else r.duration?.let { InfoRow("Recorded span", it) }
            if ((isTrip(name) && !isPhoneTrip(name)) || isSurvey(name) || isVehicleTest(name) || name.endsWith("-benchmark.csv")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { tool = "Graphs" }, modifier = Modifier.weight(1f)) { Text("Graphs") }
                    OutlinedButton(onClick = { tool = "Compare" }, modifier = Modifier.weight(1f)) { Text("Compare") }
                }
            }
            if (!isTrip(name) && r.parts.size == 1 && r.limited.isEmpty()) {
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
            } else TestRow(if (linked.isEmpty()) "Export" else "Export this step", "${r.parts.size} available · ${sizeLabel(r.parts.sumOf { it.bytes })}") {
                link.clearExportStatus()
                groupExport = false
                exporting = true
            }
            TestRow("Driver notes", notes(name).ifBlank { "Add a note" }) { editing = true }
            if (isTrip(name) || "Z-test-Markers" in name) DriveEvents(r.parts.first().file)
            if (isTrip(name)) {
                if (!isPhoneTrip(name)) FuelReview(r.parts.first().file, owner(name))
                if (!isPhoneTrip(name)) TripAnalysis(link, owner(name), name)
                var raw by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { raw = !raw }) { Text(if (raw) "Hide raw CSV" else "Preview raw CSV") }
                if (raw) {
                    val preview by produceState("Loading…", name) {
                        value = withContext(Dispatchers.IO) { link.readReport(name, true) }
                    }
                    ReportText(preview)
                }
            } else {
                Results(link, name)
                if (!isSurvey(name) && !isVehicleTest(name) && !name.endsWith("-benchmark.csv")) {
                    TestRow("View recorded signals") { tool = "Graphs" }
                    TestRow("Compare readings") { tool = "Compare" }
                }
            }
            TextButton(enabled = !link.managingFiles, onClick = { deleting = true }) {
                Text(if (linked.isEmpty()) "Delete recording" else "Delete this step", color = colors.error)
            }
        }
    }
}

@Composable
private fun RecordingExport(link: AdapterLink, steps: List<Recording>, title: String) {
    val recording = steps.first()
    val grouped = steps.size > 1
    var numericOnly by rememberSaveable { mutableStateOf(false) }
    var filtered by rememberSaveable { mutableStateOf(false) }
    val parts = if (filtered) recording.limited else steps.flatMap { it.parts }
    var chosen by rememberSaveable { mutableStateOf(if (grouped || recording.name.startsWith("Phone-")) ArrayList(parts.map { it.file.name }) else arrayListOf(recording.name)) }
    val files = parts.map { it.file }.filter { it.name in chosen }
    val single = files.singleOrNull()
    val format = when {
        files.isEmpty() -> ""
        single == null -> "ZIP"
        else -> single.exportName.substringAfterLast('.').uppercase()
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { link.export(files, it, numericOnly) }
    }
    fun select(names: List<String>) {
        numericOnly = false
        chosen = ArrayList(names)
        link.clearExportStatus()
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(stamp(recording.name), color = colors.onSurfaceVariant)
            if (!grouped && recording.limited.isNotEmpty()) {
                ToggleRow("Omit private reads", filtered, !link.managingFiles) {
                    filtered = it
                    select(listOf(recording.name))
                }
                Text("Other replies and condition labels may still identify the vehicle.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!grouped && isTrip(recording.name) && !recording.name.startsWith("Phone-")) {
                    FilterChip(selected = numericOnly, onClick = {
                        select(listOf(recording.name))
                        numericOnly = true
                    }, enabled = !link.managingFiles, label = { Text("Measurements") })
                }
                for (preset in ExportChoice.entries) {
                    if (grouped && preset == ExportChoice.Main) continue
                    val ids = preset.select(parts, recording.name)
                    if (ids.isEmpty() || (preset == ExportChoice.NoPhone && ids.size == parts.size) ||
                        (preset == ExportChoice.All && parts.size == 1)) continue
                    FilterChip(selected = !numericOnly && chosen.toSet() == ids.toSet(), enabled = !link.managingFiles,
                        onClick = { select(ids) }, label = { Text(preset.label) })
                }
                TextButton(onClick = { select(emptyList()) }, enabled = !link.managingFiles) { Text("Clear") }
            }
            if (numericOnly) {
                SectionLabel("Measurements CSV")
                Text("Numeric standard readings with elapsed time, latency, source, PID and unit. Excludes timestamps, raw replies, identifiers, estimates, GPS and motion files.")
                Text("Speed and other readings can still reveal driving patterns.", color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            } else {
                for (part in parts) {
                    if (grouped) steps.find { it.parts.first() == part }?.let { step ->
                        SectionLabel(sessionTitle(step.name) + " · " + step.time)
                    }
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
                Text("Original files can include location and vehicle identifiers.",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Text("Opening Files disconnects Bluetooth.",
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
                    numericOnly -> "measurements.csv"
                    single == null && grouped -> recording.name.removeSuffix("-before.csv") + "-diagnostics.zip"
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

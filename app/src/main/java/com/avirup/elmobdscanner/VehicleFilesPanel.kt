package com.avirup.elmobdscanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.avirup.elmobdscanner.vehicles.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHOWN = 25

private class ImportReview(val file: VehicleFile, val previous: VehicleFile?)

@Composable
internal fun VehicleFilesPanel(link: AdapterLink, go: DiagnosticActions) {
    val context = LocalContext.current
    val owner = link.vehicles
    val store = owner.store
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    val list = owner.list
    var review by remember { mutableStateOf<ImportReview?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var opened by rememberSaveable { mutableStateOf("") }
    fun work(failure: String, action: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = ""
            runCatching { action() }.onFailure { message = failure + " · " + it.message.orEmpty().take(200) }
            busy = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work("Not imported, nothing was saved") {
            val current = list?.vehicles.orEmpty()
            val next = withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { readLimited(it,VEHICLE_FILE_LIMIT) }
                    ?: error("The file could not be opened")
                val file = parseVehicleFile(bytes)
                if (store.check(file)) ImportReview(file,current.find { it.current.id == file.id }?.let { store.open(it.current) })
                else null
            }
            if (next == null) message = "This file is already in the list. Nothing changed" else review = next
        }
    }
    var exporting by remember { mutableStateOf<CatalogueEntry?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val entry = exporting
        if (uri != null && entry != null) work("Could not save the file") {
            withContext(Dispatchers.IO) {
                val output = context.contentResolver.openOutputStream(uri) ?: error("The destination could not be opened")
                output.use { it.write(store.original(entry).toByteArray()) }
            }
            message = "File saved"
        }
    }
    val enabled = !busy && !link.scanning && !link.recording && !link.pendingStart
    if (message.isNotBlank()) Text(message)
    review?.let { next ->
        ReviewPage(next,enabled,install = {
            work("Not installed") {
                withContext(Dispatchers.IO) { store.install(next.file) }
                review = null
                message = next.file.name + " installed"
                owner.filesChanged()
            }
        },cancel = { review = null })
        return
    }
    Note("Each file describes one car model. Its requests are sent only in a test you start. Standard readings work without a file.")
    val vehicles = list?.vehicles ?: return Text(if (owner.listFailed) "Could not load vehicle files." else "Loading…")
    VehicleChoice(link,enabled && link.ecuResponding,go)
    SectionLabel("Vehicles · ${vehicles.size}")
    Button(enabled = enabled,onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import a file") }
    Note("Opening Files may disconnect Bluetooth. Maximum 512 KiB.")
    list?.unreadable?.takeIf { it > 0 }?.let { Text("$it saved ${if (it == 1) "file" else "files"} cannot be read by this app version. Nothing was deleted.") }
    OutlinedTextField(search,{ search = it.take(60) },Modifier.fillMaxWidth(),singleLine = true,
        label = { Text("Search make, model or year") })
    val results = vehicles.filter { it.current.finds(search) }
    if (results.isEmpty()) Text("No vehicle found.")
    for (vehicle in results.take(SHOWN)) key(vehicle.current.id) {
        val entry = vehicle.current
        val open = opened == entry.id
        TestRow(entry.name,entry.status + (if (vehicle.imported) " · imported" else "") + " · version ${entry.version}",open) {
            opened = if (open) "" else entry.id
        }
        if (open) {
            var loaded by remember(entry) { mutableStateOf<Result<VehicleFile>?>(null) }
            LaunchedEffect(entry) { loaded = withContext(Dispatchers.IO) { runCatching { store.open(entry) } } }
            val file = loaded
            file?.onSuccess { FileDetails(it) }?.onFailure { Text("This file could not be opened.") }
            // Wait for the details above, so the buttons do not move under a finger.
            if (file != null) SectionLabel("Versions")
            if (file != null) for (version in vehicle.versions) {
                Text("Version ${version.version} · " + (if (version.path.isEmpty()) "imported" else "came with the app") +
                    if (version === entry) " · in use" else "")
                TextButton(enabled = !busy,onClick = {
                    exporting = version
                    export.launch(version.id + "-" + version.version + ".json")
                }) { Text("Save version ${version.version} as a file") }
                if (version !== entry) OutlinedButton(enabled = enabled,onClick = {
                    work("Could not change the version") {
                        withContext(Dispatchers.IO) { store.use(version) }
                        message = "Now using version ${version.version}"
                        owner.filesChanged()
                    }
                }) { Text("Use version ${version.version}") }
            }
        }
    }
    if (results.size > SHOWN) Note("${results.size - SHOWN} more. Search to narrow the list.")
}

// Where every file comes from and under which licence.
@Composable
internal fun FileSources(link: AdapterLink) {
    val list = link.vehicles.list
    var files by remember(list) { mutableStateOf<List<VehicleFile>?>(null) }
    LaunchedEffect(list) {
        if (list != null) files = withContext(Dispatchers.IO) { list.vehicles.mapNotNull { runCatching { link.vehicles.store.open(it.current) }.getOrNull() } }
    }
    val loaded = files ?: return Text("Loading…")
    for (file in loaded) {
        Text(file.name + " · version ${file.version}", style = MaterialTheme.typography.titleMedium)
        Note(file.source + "\n" + file.licence + "\n")
    }
}

@Composable
private fun ReviewPage(review: ImportReview, enabled: Boolean, install: () -> Unit, cancel: () -> Unit) {
    val file = review.file
    Text(file.name,style = MaterialTheme.typography.titleLarge)
    Text("Install only files from a source you trust. A read request can upset a poorly designed ECU.")
    review.previous?.let { old ->
        val changed = changes(old,file)
        SectionLabel("Changes from version ${old.version}")
        if (changed.isEmpty()) Text("No field changed.")
        for (change in changed) InfoRow(change.label,change.detail)
        if (changed.any { it.newApproval }) Note("New and changed fields need fresh evidence and approval.")
    }
    FileDetails(file)
    Button(enabled = enabled,onClick = install,modifier = Modifier.fillMaxWidth()) { Text("Install") }
    TextButton(onClick = cancel) { Text("Cancel") }
}

@Composable
private fun FileDetails(file: VehicleFile) {
    if (file.draft) Text("Draft. It describes a car but cannot match one or start a test yet.")
    for (cover in file.covers) Text(cover.label + if (cover.markets.isEmpty()) "" else " · " + cover.markets.joinToString())
    file.engine?.let { e ->
        InfoRow("Suggested engine values",listOfNotNull(e.energy.replaceFirstChar { it.uppercase() },e.cc?.let { "$it cc" },
            e.cylinders?.let { "$it cylinders" }).joinToString(" · "))
    }
    SectionLabel("Source")
    Text(file.source)
    Note(file.licence + " · " + file.tag)
    if (file.matches.isNotEmpty()) SectionLabel("Fits")
    for (rule in file.matches) Text("Protocol ${rule.protocol} · ECU ${rule.ecu} · " +
        (rule.check?.let { "other software, after a parked check of ${file.request(it).read}" } ?: rule.calibrations.joinToString()))
    if (file.requests.isNotEmpty()) {
        SectionLabel("Read requests · ${file.requests.size}")
        Note("Sent only in a test you start. Nothing else can be sent from a file.")
    }
    for (module in file.modules) {
        val reads = file.requests.filter { it.module == module.id }
        Text(module.name + " · ${module.send} → ${module.reply}" + if (module.optional) " · may not be fitted" else "")
        if (reads.isNotEmpty()) Note(reads.joinToString("\n") { r ->
            r.read + " · " + r.name + (r.length?.let { " · $it bytes" } ?: "") + if (r.private) " · private" else ""
        })
    }
    if (file.fields.isNotEmpty()) {
        SectionLabel("Fields · ${file.fields.size}")
        Note("Every field starts as experimental on this phone, whatever the file claims.")
    }
    for (f in file.fields) {
        Text(f.label + (if (f.unit.isEmpty()) "" else " · ${f.unit}") + (if (f.count > 1) " · ${f.count} items" else "") +
            " · claims ${f.confidence}")
        Note("${file.request(f.request).read} · ${f.scaling()}\n${f.validation}")
    }
    if (file.tests.isNotEmpty()) SectionLabel("Tests · ${file.tests.size}")
    for (test in file.tests) Text(test.title + " · ${test.requests.size} reads" + if (test.repeat > 1) " · ${test.repeat} times" else "")
    if (file.notes.isNotEmpty()) SectionLabel("Notes")
    for (note in file.notes) {
        Text(note.title,style = MaterialTheme.typography.titleSmall)
        Note(note.text)
    }
}

internal fun VehicleField.scaling(): String {
    val place = "bit $bit, $width bits" + (if (little) ", low byte first" else "") + (if (signed) ", signed" else "") +
        (condition?.let { ", only when bit ${it.bit} (${it.width} bits) is ${it.equals}" } ?: "")
    return place + when (type) {
        FieldType.Number -> (if (factor == 1.0) "" else " × ${number(factor)}") + (if (divisor == 1.0) "" else " / ${number(divisor)}") +
            (if (offset == 0.0) "" else (if (offset < 0) " − " else " + ") + number(kotlin.math.abs(offset))) + " · ${number(min)} to ${number(max)}"
        FieldType.Text -> ", text"
        else -> " · " + names.entries.joinToString { "${it.key} = ${it.value}" }
    }
}

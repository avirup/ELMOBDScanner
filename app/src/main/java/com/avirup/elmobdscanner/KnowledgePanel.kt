package com.avirup.elmobdscanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal fun readPackage(input: InputStream): VehicleKnowledge {
    val content = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(count > 0 && count + content.size() <= VehicleKnowledge.LIMIT) { "Invalid or oversized file" }
        content.write(buffer,0,count)
    }
    return VehicleKnowledge.parse(content.toByteArray().decodeToString(throwOnInvalidSequence=true))
}

@Composable
internal fun KnowledgePanel(link: AdapterLink) {
    val context = LocalContext.current
    val store = link.sessionStore
    val pair = link.tuning?.pair
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<VehicleKnowledge?>(null) }
    var packages by remember { mutableStateOf(emptyList<Installed>()) }
    var evidence by remember { mutableStateOf(emptyMap<String,String>()) }
    LaunchedEffect(revision,pair) {
        runCatching {
            packages = withContext(Dispatchers.IO) { store.installed() }
            evidence = withContext(Dispatchers.IO) { pair?.vehicleId?.let { store.fieldHistory(it) }.orEmpty() }
        }.onFailure { message = "Could not load local definitions" }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            message = ""
            runCatching {
                preview = withContext(Dispatchers.IO) {
                    val pkg = context.contentResolver.openInputStream(uri)?.use(::readPackage)
                        ?: error("Cannot open file")
                    pkg.checkUpdate(store.installed())
                    pkg
                }
            }.onFailure { message = "Import rejected · " + it.message.orEmpty().take(160) }
            busy = false
        }
    }
    var exportTag by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            message = runCatching {
                withContext(Dispatchers.IO) {
                    val original = store.installed().single { it.pkg.tag == exportTag }.pkg.json
                    val output = context.contentResolver.openOutputStream(uri) ?: error("Cannot open destination")
                    output.use { it.write(original.toByteArray()) }
                }
                "Original JSON saved"
            }.getOrElse { "Could not export package" }
            busy = false
        }
    }
    fun select(pkg: VehicleKnowledge, install: Boolean, enable: Boolean) {
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) { store.selectPackage(pkg,install,enable) }
                preview = null
                message = pkg.tag + if (enable) " enabled for matching recordings" else " disabled"
                revision++
            }.onFailure { message = "Update failed · " + it.message.orEmpty().take(160) }
            busy = false
        }
    }
    val enabled = !busy && !link.scanning && !link.recording && !link.pendingStart
    val matched = packages.filter { it.active && it.pkg.matches(pair) }.maxByOrNull { it.pkg.target.length }
    Text(pair?.let { "CAN " + it.bus + " · " + it.ecu + " · " + (it.calibration ?: "Unknown calibration") }
        ?: "Offline · identity checked on connection")
    if (pair?.vehicleId != null) {
        var showId by remember { mutableStateOf(false) }
        TextButton(onClick={ showId = !showId }) { Text(if (showId) "Hide vehicle ID" else "Show hashed vehicle ID") }
        if (showId) ReportText(pair.vehicleId)
    } else if (pair != null) Text("No verified VIN. Vehicle-specific evidence is unavailable.")
    Text(matched?.let { "Using " + it.pkg.tag } ?: "Bundled definitions only")
    Text("New fields stay in Diagnostics until evidence review and approval. They decode existing research replies only. Enable raw responses to keep unknown bytes for later analysis.",
        style=MaterialTheme.typography.bodySmall)
    if (link.eon) Text("For trips, enable Hyundai comparison under ECU research.",style=MaterialTheme.typography.bodySmall)
    if (message.isNotBlank()) Text(message)
    val pkg = preview
    if (pkg == null) {
        Button(enabled=enabled,onClick={ picker.launch(arrayOf("*/*")) }) { Text("Import JSON") }
        Text("Opening Files may disconnect Bluetooth. Maximum 128 KiB.",style=MaterialTheme.typography.bodySmall)
    } else {
        SectionLabel("Review " + pkg.tag)
        val old = packages.singleOrNull { it.active && it.pkg.target == pkg.target }?.pkg
        if (old != null) {
            val prior = old.fields.associateBy { it.measurement.id }
            val next = pkg.fields.associateBy { it.measurement.id }
            for ((id,before) in prior) {
                val after=next[id]
                if (before!=after) {
                    Text(before.measurement.label+" · "+before.measurement.formula+" · "+before.declared.code)
                    Text(when {
                        after==null -> "Removed from this package"
                        after.key==before.key -> "Label change · review retained"
                        else -> "New interpretation · fresh evidence and approval required"
                    })
                }
            }
            Text("Replaces " + old.tag + " · " + (next.keys-prior.keys).size + " added · " +
                next.count { (id,f) -> id in prior && prior[id] != f } + " changed · " +
                (prior.keys-next.keys).size + " removed")
        }
        PackageDetails(pkg,pair,emptyMap())
        Button(enabled=enabled,onClick={ select(pkg,true,true) }) { Text("Install and enable") }
        TextButton(enabled=!busy,onClick={ preview=null }) { Text("Cancel") }
        return
    }
    if (packages.isNotEmpty()) SectionLabel("Saved versions")
    for (entry in packages) key(entry.pkg.tag) {
        var expanded by remember { mutableStateOf(false) }
        TestRow(entry.pkg.tag, (if (entry.active) "Enabled" else "Archived") + " · " +
            entry.pkg.calibration,expanded) { expanded = !expanded }
        if (expanded) {
            PackageDetails(entry.pkg,pair,evidence)
            TextButton(enabled=enabled,onClick={
                exportTag = entry.pkg.tag
                export.launch(entry.pkg.tag + ".json")
            }) { Text("Save original JSON") }
            OutlinedButton(enabled=enabled,onClick={ select(entry.pkg,false,!entry.active) }) {
                Text(if (entry.active) "Disable" else "Restore this version")
            }
        }
    }
}

@Composable
private fun PackageDetails(pkg: VehicleKnowledge, pair: Pairing?, evidence: Map<String,String>) {
    Text("CAN " + pkg.bus + " · ECU " + pkg.ecu + " · " + pkg.calibration)
    Text(if (pkg.vehicle == null) "All vehicles with this calibration" else "Vehicle " + pkg.vehicle)
    if (pair != null) Text(if (pkg.matches(pair)) "Matches connected ECU" else "Different or unverified ECU")
    Text(pkg.source + " · " + pkg.licence)
    Text("B claims start at D experimental. E is raw. X is disabled.",style=MaterialTheme.typography.bodySmall)
    for (field in pkg.fields) {
        val def = field.measurement
        HorizontalDivider()
        Text(def.label + " · " + def.unit + " · " + field.declared.code + " → " + def.confidence.code)
        Text(field.key + " · " + def.request + " · " + field.length + " bytes\n" +
            def.formula + (if (field.signed) " signed" else " unsigned") + "\n" +
            def.expectedRange + " · " + field.validation,style=MaterialTheme.typography.bodySmall)
        field.reference?.let { Text("Compare with "+it.pid+" ± "+it.tolerance+" within "+it.skewMs+" ms · "+it.conditions.joinToString()) }
        if (field.lookup.isNotEmpty()) Text(field.lookup.toString(),style=MaterialTheme.typography.bodySmall)
        evidence[field.key]?.let { Text(it) }
    }
}

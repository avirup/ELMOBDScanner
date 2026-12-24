package com.avirup.elmobdscanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.avirup.elmobdscanner.vehicles.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun ResearchReview(link: AdapterLink, files: ()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val store=link.sessionStore
    var entries by remember { mutableStateOf(emptyList<CatalogueEntry>()) }
    var pkg by remember { mutableStateOf<VehicleFile?>(null) }
    var rides by remember { mutableStateOf(emptyList<ResearchRide>()) }
    var tag by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var held by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf("") }
    var zipName by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var reviews by remember { mutableStateOf(emptyList<FieldReview>()) }
    var confirm by remember { mutableStateOf<FieldReview?>(null) }
    fun discard() {
        if (zipName.startsWith("review-") && '/' !in zipName) File(context.cacheDir,zipName).delete()
        zipName=""
        preview=""
    }
    LaunchedEffect(Unit) {
        runCatching {
            val found=withContext(Dispatchers.IO) { store.rides(store.directory) }
            // Only files that describe a recorded car are useful here.
            entries=withContext(Dispatchers.IO) { link.vehicles.store.list().vehicles.flatMap { it.versions }
                .filter { entry -> found.any { it.fits(entry.id,entry.matches) } } }
            rides=found
        }.onFailure { message="Could not read recording history" }
    }
    LaunchedEffect(tag,entries) {
        pkg=null
        val entry=entries.find { it.id+"@"+it.version==tag } ?: return@LaunchedEffect
        runCatching { pkg=withContext(Dispatchers.IO) { link.vehicles.store.open(entry) } }.onFailure { message="This vehicle file could not be opened" }
    }
    val file=pkg
    val available=rides.filter { file==null || it.fits(file.id,file.matches) }
    val chosen=available.filter { it.name in selected }
    val vehicle=chosen.firstOrNull()?.vehicle
    LaunchedEffect(vehicle,file,revision) {
        reviews=emptyList()
        if (vehicle!=null && file!=null) runCatching {
            reviews=withContext(Dispatchers.IO) { file.fields.filter { !file.request(it.request).private }.map { store.review(vehicle,file,it) } }
        }.onFailure { message="Unable to load assessments" }
    }
    val enabled=!busy && !link.recording && !link.pendingStart && !link.scanning
    val destination=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri!=null) scope.launch {
            busy=true
            message=runCatching {
                withContext(Dispatchers.IO) {
                    require(zipName.startsWith("review-") && '/' !in zipName)
                    File(context.cacheDir,zipName).inputStream().use { input ->
                        requireNotNull(context.contentResolver.openOutputStream(uri)).use { input.copyTo(it) }
                    }
                }
                discard()
                "Research ZIP saved"
            }.getOrElse { "Export failed. Prepare the preview again." }
            busy=false
        }
    }
    fun decide(field: VehicleField, decision: Decision) {
        if (vehicle==null || file==null) return
        scope.launch {
            busy=true
            discard()
            runCatching {
                withContext(Dispatchers.IO) { store.decide(vehicle,file,field,decision) }
                revision++
                message=field.label+" · "+decision.name
            }.onFailure { message="Could not save decision" }
            busy=false
        }
    }
    SectionLabel("Vehicle file")
    TextButton(onClick=files,enabled=enabled) { Text("Open vehicle files") }
    for (option in listOf<CatalogueEntry?>(null)+entries) {
        val id=option?.let { it.id+"@"+it.version }.orEmpty()
        ToggleRow(option?.let { it.name+" · version "+it.version } ?: "Export recorded telemetry only",id==tag,enabled && id!=tag) {
            discard()
            tag=id
            selected=arrayListOf()
            held=""
            message=""
        }
    }
    SectionLabel("Recordings · "+chosen.size+" selected")
    Text("Choose recordings from one vehicle. Only completed, identified drives with speed above 5 km/h can qualify. The first replay fixes each ride’s role for that field version.",style=MaterialTheme.typography.bodySmall)
    if (available.isEmpty()) Text("No recordings fit this vehicle file.")
    for (ride in available) key(ride.name) {
        val checked=ride.name in selected
        ToggleRow(stamp(ride.name)+" · "+sessionTitle(ride.name)+
            (ride.vehicle?.let { " · "+it.take(6) } ?: " · unverified"),checked,
            enabled && (chosen.isEmpty() || vehicle==ride.vehicle)) {
            discard()
            selected=ArrayList(if (it) selected+ride.name else selected-ride.name)
            if (!it && held==ride.name) held=""
            message=""
        }
        if (checked && file!=null && ride.complete && vehicle!=null && isTrip(ride.name)) {
            val existing=reviews.flatMap { it.observations }.filter { it.session==ride.name }
            if (existing.isNotEmpty()) Text(if (existing.any { it.held }) "Validation evidence" else "Development evidence")
            if (existing.size<reviews.size) ToggleRow("Reserve for validation",held==ride.name,enabled) {
                discard()
                held=if (it) ride.name else ""
            }
        }
    }
    if (file!=null) Button(enabled=enabled && chosen.isNotEmpty(),onClick={
        scope.launch {
            busy=true
            discard()
            runCatching {
                val summary=withContext(Dispatchers.IO) {
                    store.assess(file,chosen,held)
                }
                revision++
                message=summary
            }.onFailure { message="Replay failed · "+it.message.orEmpty().take(120) }
            busy=false
        }
    }) { Text("Reprocess selected recordings") }
    if (busy) LinearProgressIndicator()
    if (message.isNotBlank()) Text(message)
    SectionLabel("Research export")
    Text("Includes relative times, numeric OBD samples, blocks described by the chosen vehicle file, preset markers, polling and evidence. Excludes GPS, motion, identification replies and custom notes. Field names are replaced by numbers.",style=MaterialTheme.typography.bodySmall)
    OutlinedButton(enabled=enabled && chosen.isNotEmpty(),onClick={
        scope.launch {
            busy=true
            discard()
            runCatching {
                val zip=File.createTempFile("review-",".zip",context.cacheDir)
                zipName=zip.name
                preview=withContext(Dispatchers.IO) {
                    zip.outputStream().use { researchArchive(chosen,file,it,reviews) }
                }
            }.onFailure { discard(); message="Could not prepare ZIP · "+it.message.orEmpty().take(100) }
            busy=false
        }
    }) { Text("Prepare ZIP preview") }
    if (preview.isNotEmpty()) {
        ReportText(preview)
        Button(enabled=enabled,onClick={ destination.launch("OBD-research.zip") }) { Text("Save research ZIP") }
        TextButton(onClick={ discard() },enabled=enabled) { Text("Discard preview") }
    }
    if (reviews.isNotEmpty()) SectionLabel("Evidence across all rides for this vehicle")
    for (review in reviews) key(review.key) {
        val field=review.field
        var expanded by remember { mutableStateOf(false) }
        TestRow(field.label, (review.decision?.name ?: "Unreviewed")+" · "+
            review.qualifying.size+" qualifying rides · "+if (review.approved) "approved" else "experimental",
            expanded) { expanded=!expanded }
        if (expanded) {
            Text(review.key+" · "+field.unit)
            Text(field.validation)
            field.reference?.let { Text("Compared with "+it+" · within "+TestLimits.SKEW_MS+" ms") }
            for (reason in review.missing) Text("• "+reason)
            for (obs in review.independent) {
                Text(stamp(obs.session)+" · "+(if (!obs.eligible) "Research only" else if (obs.held) "Validation" else "Development"))
                Text(obs.result.describe(),style=MaterialTheme.typography.bodySmall)
            }
            Button(enabled=enabled && review.missing.isEmpty() && !review.approved,onClick={ confirm=review }) { Text("Approve interpretation") }
            Row {
                TextButton(enabled=enabled,onClick={ decide(field,Decision.Diagnostics) }) { Text("Keep in Diagnostics") }
                TextButton(enabled=enabled,onClick={ decide(field,Decision.Reject) }) { Text("Reject") }
            }
            if (review.history.isNotEmpty()) ReportText(review.history.joinToString("\n"))
        }
    }
    confirm?.let { review ->
        val field=review.field
        AlertDialog(onDismissRequest={ confirm=null },title={ Text("Approve "+field.label+"?") },
            text={ Text("Confirm you verified the meaning, units, tolerance and independent validation ride. This saves your approval. For now the reading stays in Diagnostics and does not replace "+field.reference+" on the dashboard.") },
            confirmButton={ TextButton(onClick={ confirm=null; decide(field,Decision.Approve) }) { Text("Confirm and approve") } },
            dismissButton={ TextButton(onClick={ confirm=null }) { Text("Cancel") } })
    }
}

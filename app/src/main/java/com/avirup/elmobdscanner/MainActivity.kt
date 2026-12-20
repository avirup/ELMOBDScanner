package com.avirup.elmobdscanner

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val colors = darkColorScheme(
    background = Color(0xFF101619),
    surface = Color(0xFF1C262A),
    primary = Color(0xFF68EDC1),
    onSurfaceVariant = Color(0xFFB5C5CA)
)

class MainActivity : ComponentActivity() {
    private val link by lazy { AdapterLink(applicationContext) }
    private val access = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        link.refresh()
    }

    override fun onResume() {
        super.onResume()
        link.refresh()
    }

    override fun onStop() {
        link.disconnect()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            MaterialTheme(colorScheme = colors) {
                ScannerScreen(version, link, requestAccess = {
                    if (Build.VERSION.SDK_INT >= 31) access.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }, settings = {
                    val intent = if (link.needsAccess) {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    } else Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    startActivity(intent)
                })
            }
        }
    }
}

@Composable
private fun ScannerScreen(version: String, link: AdapterLink, requestAccess: () -> Unit, settings: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(link.recording, link.scanning, view) {
        view.keepScreenOn = link.recording || link.scanning
        onDispose { view.keepScreenOn = false }
    }
    val type = MaterialTheme.typography
    var expanded by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showSaved by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_scanner), null, Modifier.size(42.dp))
                Spacer(Modifier.width(8.dp))
                Text("ELMOBDScanner", style = type.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            Text("VEHICLE PROFILE", color = colors.primary, style = type.labelLarge)
            Text("Hyundai Eon", style = type.displaySmall, fontWeight = FontWeight.Bold)
            Text("2012 D-Lite+  ·  814 cc petrol  ·  5-speed manual", color = colors.onSurfaceVariant)
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("DETACHI Mini ELM327", style = type.titleMedium)
                    HorizontalDivider()
                    Text(link.status, color = colors.primary, style = type.titleMedium)
                    if (link.active) {
                        Text(link.selected?.label.orEmpty())
                        if (link.recording) {
                            Button(onClick = link::stopRecording, enabled = !link.stopping,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(if (link.benchmarking) "Stop benchmark" else "Stop and save")
                            }
                            if (link.phoneStatus.isNotBlank()) Text(link.phoneStatus)
                        } else if (link.reply.isNotBlank()) {
                            Text("While parked, switch the ignition on. The engine may stay off.")
                            if (link.targets.isNotEmpty()) {
                                Text("Parked diagnostics", style = type.titleMedium)
                                Text("Before includes VIN if available. Keep snapshots private.", style = type.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { link.startSnapshot(true) }, modifier = Modifier.weight(1f)) {
                                        Text("Before drive")
                                    }
                                    OutlinedButton(onClick = { link.startSnapshot(false) }, modifier = Modifier.weight(1f)) {
                                        Text("After drive")
                                    }
                                }
                                HorizontalDivider()
                                HyundaiTest(link)
                                HorizontalDivider()
                                PhoneOptions(link)
                                ProfilePicker(link)
                                Button(onClick = link::startRecording, modifier = Modifier.fillMaxWidth()) {
                                    Text("Start live recording")
                                }
                                if (0x0C in link.targets) {
                                    OutlinedButton(onClick = link::startBenchmark, modifier = Modifier.fillMaxWidth()) {
                                        Text("Benchmark sampling · 2 × 15 s")
                                    }
                                    Text("Park outdoors at idle. Keep this screen open during both runs.",
                                        style = type.bodySmall)
                                } else Text("Benchmark unavailable · RPM was not advertised.")
                            }
                            OutlinedButton(onClick = link::scan, enabled = !link.scanning,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(if (link.scanning) "Discovering…" else "Discover ECU and PIDs")
                            }
                        }
                        OutlinedButton(onClick = { link.disconnect() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Disconnect")
                        }
                    } else {
                        if (link.needsAccess) {
                            Button(onClick = requestAccess) { Text("Allow nearby devices") }
                        } else if (link.devices.isNotEmpty()) {
                            Box {
                                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(link.selected?.label ?: "Select paired device")
                                }
                                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                    link.devices.forEach { adapter ->
                                        DropdownMenuItem(text = { Text(adapter.label) }, onClick = {
                                            expanded = false
                                            link.select(adapter)
                                        })
                                    }
                                }
                            }
                            Button(onClick = link::connect, enabled = link.selected != null,
                                modifier = Modifier.fillMaxWidth()) {
                                Text("Connect and identify")
                            }
                        }
                        TextButton(onClick = settings) {
                            Text(if (link.needsAccess) "App settings" else "Bluetooth settings")
                        }
                        if (!link.needsAccess) TextButton(onClick = link::refresh) { Text("Refresh devices") }
                    }
                    if (link.reply.isNotBlank() && !link.recording) {
                        Text("LAST ATI REPLY", style = type.labelLarge)
                        SelectionContainer { Text(link.reply, fontFamily = FontFamily.Monospace) }
                    }
                }
            }
            if (!link.recording && link.lastDiagnostics.isNotBlank()) {
                var showDiagnostics by remember { mutableStateOf(false) }
                TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                    Text(if (showDiagnostics) "Hide diagnostics" else "View last diagnostic snapshot")
                }
                if (showDiagnostics) SelectionContainer {
                    Column { link.lastDiagnostics.chunked(3500).forEach { Text(it) } }
                }
            }
            if (!link.recording) SessionExport(link)
            if (!link.recording && !link.scanning && link.saved.isNotEmpty()) {
                val exportScan = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/plain")
                ) { uri -> if (uri != null) link.exportScan(uri) }
                OutlinedButton(onClick = { exportScan.launch("Eon-discovery.txt") }) {
                    Text("Export saved discovery report")
                }
                Text("Includes adapter label and raw replies. Opening Files disconnects Bluetooth.",
                    style = type.bodySmall)
                if (link.scanExportStatus.isNotEmpty()) Text(link.scanExportStatus)
            }
            if (!link.recording && link.live.isEmpty() && link.lastBenchmark.isNotBlank()) {
                Text("Last saved benchmark", style = type.titleLarge)
                SelectionContainer { Text(link.lastBenchmark) }
            }
            if (link.live.isNotEmpty()) LiveValues(link)
            if (link.report.isNotBlank() && !link.recording) {
                Text("Discovery results", style = type.titleLarge)
                Text("Advertised support. Recording polls recognized PIDs and adapter voltage.")
                SelectionContainer { Text(link.report) }
            }
            if (link.transcript.isNotEmpty()) {
                OutlinedButton(onClick = { showLog = !showLog }) {
                    Text(if (showLog) "Hide raw replies" else "Show raw replies")
                }
                if (showLog) SelectionContainer { Text(link.transcript, fontFamily = FontFamily.Monospace) }
            }
            if (link.saved.isNotEmpty()) {
                TextButton(onClick = { showSaved = !showSaved }) {
                    Text(if (showSaved) "Hide saved scan" else "View last saved scan")
                }
                if (showSaved) SelectionContainer { Text(link.saved) }
            }
            Text("Leaving this screen stops recording and disconnects Bluetooth.",
                color = colors.onSurfaceVariant)
            Text("${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
                color = colors.onSurfaceVariant)
            Text("Phase 1G  ·  v$version", style = type.labelLarge, color = colors.primary)
        }
    }
}

@Composable
private fun PhoneOptions(link: AdapterLink) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        link.gpsEnabled = it[Manifest.permission.ACCESS_FINE_LOCATION] == true
        denied = !link.gpsEnabled
    }
    Text("Phone recording", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("GPS route and speed", Modifier.weight(1f))
        Switch(checked = link.gpsEnabled, onCheckedChange = { enabled ->
            if (enabled && context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            } else link.gpsEnabled = enabled
        })
    }
    if (denied) Text("Allow precise location in App settings to record GPS. OBD still works.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Accelerometer and gyro", Modifier.weight(1f))
        Switch(checked = link.motionEnabled, onCheckedChange = { link.motionEnabled = it })
    }
}

@Composable
private fun ProfilePicker(link: AdapterLink) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Compare Hyundai and standard OBD", Modifier.weight(1f))
        Switch(checked = link.compareEon, onCheckedChange = link::toggleComparison)
    }
    Text("Keeps all standard readings. Adds experimental engine blocks at a lower overall update rate. Export ZIP for paired readings and raw bytes.",
        style = MaterialTheme.typography.bodySmall)
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Profile · ${link.profile.title} ▾")
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            Profile.entries.forEach { mode ->
                DropdownMenuItem(text = { Text(mode.title) }, onClick = {
                    link.chooseProfile(mode)
                    expanded = false
                })
            }
        }
    }
}

@Composable
private fun LiveValues(link: AdapterLink) {
    val values = link.live
    val recording = link.recording
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(recording) {
        while (recording) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    Text(if (recording) "Live readings" else "Last readings · stopped",
        style = MaterialTheme.typography.titleLarge)
    val last = values.values.maxOf { it.endMs }
    val elapsed = ((if (recording) maxOf(now, last) else last) - link.startedAt) / 1000.0
    fun hz(count: Int) = if (elapsed < 1) "…" else "%.2f Hz".format(count / elapsed)
    Text("Successful replies · ${hz(link.validCounts.values.sum())} session average")
    values.values.forEach { transaction ->
        val rate = if (transaction.command in snapshotCommands && transaction.samples.any { it.quality == "valid" })
            "snapshot" else hz(link.validCounts[transaction.command] ?: 0)
        val visible = transaction.samples.filterNot { it.quality == "legacy-unverified" }
        visible.ifEmpty { listOf(Reading("Raw block", "7E8", "", "", "Saved for later decoding")) }.forEach { sample ->
            val age = (now - transaction.endMs).coerceAtLeast(0) / 1000
            val candidate = sample.quality in setOf("experimental","unscaled")
            val value = if (sample.quality == "valid" || candidate) "${sample.value} ${sample.unit}" else "— ${sample.quality}"
            Column {
                Text(sample.signal, style = MaterialTheme.typography.titleMedium)
                Text(value, color = if (candidate) Color(0xFFCCAEFF) else if (sample.quality == "valid") colors.primary else colors.onSurfaceVariant,
                    style = if (value.length > 50) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge)
                Text("${transaction.command} · ${sample.source} · $rate" + (if (candidate) " · experimental" else "") + if (recording) " · ${age}s ago" else "",
                    color = colors.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun SessionExport(link: AdapterLink) {
    val files = link.sessions
    if (files.isEmpty()) return
    var selected by rememberSaveable(files.first()) { mutableStateOf(files.first()) }
    var expanded by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        if (it != null) link.export(selected, it)
    }
    val bundle = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) link.export(selected, it, true)
    }
    val limited = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) link.export(selected, it, bundle = true, filtered = true)
    }
    Text("Saved recordings", style = MaterialTheme.typography.titleMedium)
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("$selected  ▾") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            files.forEach { file ->
                DropdownMenuItem(text = { Text(file) }, onClick = {
                    selected = file
                    expanded = false
                })
            }
        }
    }
    if (isTrip(selected)) key(selected) { TripAnalysis(link, selected) }
    Button(onClick = { save.launch(selected) }) { Text("Export CSV") }
    OutlinedButton(onClick = { bundle.launch(selected.removeSuffix(".csv") + ".zip") }) {
        Text(if ("-hyundai-" in selected) "Export diagnostic ZIP" else "Export session ZIP")
    }
    if (link.canFilter(selected)) {
        OutlinedButton(onClick = { limited.launch(selected.removeSuffix(".csv") + "-filtered.zip") }) {
            Text("Export ZIP without VIN and serial requests")
        }
        Text("Also omits tester IDs and legacy identification. Other raw records and condition labels may still identify the car.",
            style = MaterialTheme.typography.bodySmall)
    }
    Text(if ("-hyundai-" in selected)
        "Private · raw replies can include VIN and serial numbers. ZIP includes a report and command summary for completed scans."
        else "ZIP includes matching phone logs and may reveal your location. Export parked snapshots separately.",
        style = MaterialTheme.typography.bodySmall)
    Text("Opening the file picker disconnects Bluetooth.", color = colors.onSurfaceVariant)
    if (link.exportStatus.isNotBlank()) Text(link.exportStatus)
}

@Composable
private fun HyundaiTest(link: AdapterLink) {
    var expanded by remember { mutableStateOf(false) }
    var condition by remember { mutableStateOf("") }
    var showTargets by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Experiment?>(null) }
    OutlinedButton(onClick = { expanded = !expanded }, enabled = !link.scanning,
        modifier = Modifier.fillMaxWidth()) { Text(if (expanded) "Hide experimental tests" else "Hyundai experimental diagnostics") }
    if (expanded) {
        Text("Run all tests in one parked session or select a single test. Repeat under another condition to compare.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(condition, { condition = it.filter { c -> c.isLetterOrDigit() || c in " -_" }.take(36) },
            label = { Text("Test condition (optional)") }, placeholder = { Text("Warm idle AC off") },
            singleLine = true)
        Button(onClick = { chosen = Experiment.All }, modifier = Modifier.fillMaxWidth()) {
            Text("Run all diagnostics")
        }
        Text("Includes private ECU identifiers. Export the newest hyundai-All recording as one ZIP.",
            style = MaterialTheme.typography.bodySmall)
        Text("For unmapped engine signals, compare two Engine captures changing one condition. Byte changes alone cannot identify a sensor.",
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { showTargets = !showTargets }) {
            Text(if (showTargets) "Hide research targets" else "Unmapped engine signals")
        }
        if (showTargets) {
            Text("Use the condition label for paired tests. No verified decoding is available for these targets.",
                style = MaterialTheme.typography.bodySmall)
            for ((label, signals) in researchTargets) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(signals, style = MaterialTheme.typography.bodySmall)
            }
        }
        for (test in Experiment.entries.drop(1)) {
            OutlinedButton(onClick = { chosen = test }, modifier = Modifier.fillMaxWidth()) {
                Text(test.title)
            }
            Text(test.description, style = MaterialTheme.typography.bodySmall)
        }
    }
    chosen?.let { test ->
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text(test.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(test.description + "\n\nPark outdoors in neutral with the parking brake set. " +
                        "Keep ignition on and stay parked until the test finishes. " +
                        "The Eon may lack this module. These readings are unverified. " +
                        "Do not rely on them for repairs or safety checks.\n\n" +
                        "Adapted from OBDb Hyundai-i10 · CC BY-SA 4.0\nhttps://github.com/OBDb/Hyundai-i10\n" +
                        "https://creativecommons.org/licenses/by-sa/4.0/")
                }
            },
            confirmButton = { TextButton(onClick = {
                chosen = null
                link.startHyundai(test, condition.trim())
            }) { Text("Parked · Run test") } },
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TripAnalysis(link: AdapterLink, name: String) {
    var open by remember { mutableStateOf(false) }
    var ve by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var carbon by remember { mutableStateOf("") }
    var options by remember { mutableStateOf(false) }
    var mass by remember { mutableStateOf("") }
    var rolling by remember { mutableStateOf("") }
    var efficiency by remember { mutableStateOf("") }
    var gears by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("") }
    TextButton(onClick = { open = !open }) { Text(if (open) "Hide trip diagnostics" else "Experimental trip diagnostics") }
    if (!open) return
    TextButton(onClick = { options = !options }) {
        Text(if (options) "Hide model inputs" else "Optional fuel, gear and power models")
    }
    if (options) {
        Text("Leave inputs blank for recorded metrics only. Optional E20 model assumes 13.5 AFR, 0.75 kg/L and constant VE. Ignores enrichment and fuel cut.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(ve, { ve = it }, label = { Text("Volumetric efficiency %") }, enabled = !busy)
        OutlinedTextField(price, { price = it }, label = { Text("Petrol price ₹/L") }, enabled = !busy)
        OutlinedTextField(carbon, { carbon = it }, label = { Text("Tailpipe kg CO₂/L") }, enabled = !busy)
        OutlinedTextField(mass, { mass = it }, label = { Text("Loaded mass kg") }, enabled = !busy)
        OutlinedTextField(rolling, { rolling = it }, label = { Text("Rolling coefficient") }, enabled = !busy)
        OutlinedTextField(efficiency, { efficiency = it }, label = { Text("Brake thermal efficiency %") },
            supportingText = { Text("Optional power and torque model. Requires VE.") }, enabled = !busy)
        OutlinedTextField(gears, { gears = it }, label = { Text("RPM per km/h · gears 1–5") },
            supportingText = { Text("Five comma-separated values, highest first") }, enabled = !busy)
    }
    OutlinedButton(enabled = !busy, onClick = {
        val ratios = if (gears.isBlank()) emptyList() else gears.split(',').map { it.trim().toDoubleOrNull() ?: Double.NaN }
        fun positive(s: String) = s.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        val input = TripSettings(positive(ve), positive(price), positive(carbon), ratios, positive(mass), positive(rolling), positive(efficiency))
        output = when {
            ve.isNotBlank() && (input.ve == null || input.ve > 100) -> "Enter VE between 0 and 100%."
            (price.isNotBlank() || carbon.isNotBlank()) && input.ve == null -> "Enter VE to estimate fuel use."
            price.isNotBlank() && input.price == null -> "Enter a positive price."
            carbon.isNotBlank() && input.co2 == null -> "Enter a positive CO₂ factor."
            (mass.isNotBlank() || rolling.isNotBlank()) && (input.mass == null || input.rolling == null ||
                input.rolling >= 1) -> "Enter mass and a rolling coefficient between 0 and 1."
            efficiency.isNotBlank() && (input.ve == null || input.efficiency == null || input.efficiency >= 100) ->
                "Enter VE and efficiency between 0 and 100%."
            ratios.isNotEmpty() && (ratios.size != 5 || ratios.any { !it.isFinite() || it <= 0 } ||
                ratios.zipWithNext().any { it.first <= it.second }) -> "Check gear calibration."
            else -> {
                busy = true
                link.analyse(name, input) { output = it; busy = false }
                "Reading saved trips…"
            }
        }
    }) { Text("Calculate report") }
    if (output.isNotEmpty()) SelectionContainer { Text(output) }
}

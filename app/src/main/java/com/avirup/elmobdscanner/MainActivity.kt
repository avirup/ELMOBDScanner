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
                if (showDiagnostics) SelectionContainer { Text(link.lastDiagnostics) }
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
    Text("Valid requests · ${hz(link.validCounts.values.sum())} session average")
    values.values.forEach { transaction ->
        val rate = if (transaction.command in snapshotCommands && transaction.samples.any { it.quality == "valid" })
            "snapshot" else hz(link.validCounts[transaction.command] ?: 0)
        transaction.samples.forEach { sample ->
            val age = (now - transaction.endMs).coerceAtLeast(0) / 1000
            val value = if (sample.quality == "valid") "${sample.value} ${sample.unit}" else "— ${sample.quality}"
            Column {
                Text(sample.signal, style = MaterialTheme.typography.titleMedium)
                Text(value, color = if (sample.quality == "valid") colors.primary else colors.error,
                    style = if (value.length > 50) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge)
                Text("${transaction.command} · ${sample.source} · $rate" + if (recording) " · ${age}s ago" else "",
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
    Button(onClick = { save.launch(selected) }) { Text("Export CSV") }
    OutlinedButton(onClick = { bundle.launch(selected.removeSuffix(".csv") + ".zip") }) {
        Text("Export session ZIP")
    }
    Text("ZIP includes matching phone logs and may reveal your location. Export parked snapshots separately.",
        style = MaterialTheme.typography.bodySmall)
    Text("Opening the file picker disconnects Bluetooth.", color = colors.onSurfaceVariant)
    if (link.exportStatus.isNotBlank()) Text(link.exportStatus)
}

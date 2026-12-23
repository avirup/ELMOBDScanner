package com.avirup.elmobdscanner

import android.Manifest
import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun clock(): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    return now
}

@Composable
internal fun RecordingClock(link: AdapterLink, size: Boolean) {
    val sec = ((clock() - link.startedAt) / 1000).coerceAtLeast(0)
    val duration = "%02d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60)
    val file = if (size) " · %.2f MB".format(link.sessionBytes / 1e6) else ""
    Text("REC $duration$file", color = colors.error, style = MaterialTheme.typography.bodySmall)
}

private class DisplayPrefs(context: Context) {
    // Continue using the last layout chosen before automatic polling.
    private val legacy = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
        .getString("profile", "Driving")
    private val prefs = context.getSharedPreferences("display-$legacy", Context.MODE_PRIVATE)
    private fun load(key: String) = prefs.getString(key, "").orEmpty().split(",").filter { it.isNotEmpty() }
    var order by mutableStateOf(load("order"))
    var hidden by mutableStateOf(load("hidden"))
    var pins by mutableStateOf(load("pins"))
    var selected by mutableStateOf(load("selected"))
    var graphs by mutableStateOf(if (prefs.contains("graphs")) load("graphs") else
        listOf("010C", "010D"))

    fun save() {
        prefs.edit().putString("order", order.joinToString(","))
            .putString("hidden", hidden.joinToString(","))
            .putString("pins", pins.joinToString(","))
            .putString("selected", selected.joinToString(","))
            .putString("graphs", graphs.joinToString(",")).apply()
    }
}

private fun List<String>.toggle(id: String) = if (id in this) this - id else this + id

@Composable
internal fun LiveData(link: AdapterLink, home: () -> Unit, recordings: () -> Unit, diagnostics: () -> Unit) {
    val context = LocalContext.current
    val type = MaterialTheme.typography
    val busy = link.recording || link.pendingStart
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        link.startRecording()
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var panel by rememberSaveable { mutableStateOf("") }
    val prefs = remember { DisplayPrefs(context) }
    val connected = link.active && link.ecuResponding && link.targets.isNotEmpty()
    val ready = if (link.vehicleEnabled) connected else link.hasPhoneInput && !link.scanning
    val calibrated = link.window.ratios.isNotEmpty()
    val available = remember(link.selectable, link.liveSession, link.active, calibrated) {
        val commands = (if (link.active) link.selectable else names.keys.toList()).map { "01" + hex(it) } + "ATRV"
        displaySignals(commands) + calculated.values.filter {
            (it.request != "GEAR" || calibrated) && (it.request !in tripOnly || link.liveSession) && commands.containsAll(it.dependencies)
        }.map { it.request }
    }
    val ordered = (prefs.order + available).distinct().filter { it in available }.sortedBy { it !in prefs.pins }
    DisposableEffect(link) {
        link.viewLive(true)
        onDispose { link.viewLive(false) }
    }
    val listState = rememberLazyListState()
    val visibleRows by remember { derivedStateOf {
        listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet()
    } }
    LaunchedEffect(available, prefs.pins, prefs.hidden, prefs.graphs, prefs.selected, tab, visibleRows) {
        val demand = if (tab == 1) prefs.graphs else (visibleRows + prefs.pins + prefs.selected) - prefs.hidden.toSet()
        link.dashboardPreview(demand.filter { it in available }.flatMap { outputs.getValue(it).dependencies }.toSet())
    }
    fun back() { if (panel.isNotEmpty()) panel = "" else home() }
    BackHandler(enabled = panel.isNotEmpty()) { back() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::back) { ToolIcon(R.drawable.ic_arrow_left, "Back") }
            Text(panel.ifEmpty { "Live data" }, Modifier.weight(1f), style = type.headlineSmall)
            if (panel.isEmpty()) {
                IconButton(onClick = recordings, enabled = !busy) {
                    ToolIcon(R.drawable.ic_files, "Saved recordings", tint = LocalContentColor.current)
                }
                IconButton(onClick = { panel = "Recording settings" }) {
                    ToolIcon(R.drawable.ic_sliders_horizontal, "Recording settings")
                }
            }
        }
        HorizontalDivider()
        if (panel == "Recording settings") {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                RecordingSettings(link, !busy)
            }
        } else if (panel.isNotEmpty()) {
            DisplayEditor(ordered, prefs, panel == "Graph selection", Modifier.weight(1f))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (link.fullHyundai) "Full Hyundai capture" else "Automatic polling", Modifier.weight(1f))
                TextButton(onClick = {
                    panel = if (tab == 1) "Graph selection" else "Display order"
                }) { Text(if (tab == 1) "Select" else "Arrange") }
            }
            TabRow(tab, containerColor = colors.background) {
                listOf("Values", "Graphs").forEachIndexed { i, label ->
                    Tab(selected = i == tab, onClick = { tab = i }, text = { Text(label) })
                }
            }
            if (!connected && !busy) {
                Text(when {
                    !link.vehicleEnabled -> if (ready) "Phone sensors only" else "Select a recording source in settings."
                    link.scanning -> "Checking ECU…"
                    link.active -> "ECU unavailable"
                    else -> "Disconnected · Connect the scanner from Home."
                },
                    Modifier.padding(vertical = 12.dp), color = colors.onSurfaceVariant)
            }
            key(tab) {
                if (!connected && (!busy || link.phoneOnlySession)) Spacer(Modifier.weight(1f))
                else {
                    val ids = ordered.filter { if (tab == 1) it in prefs.graphs else it !in prefs.hidden }
                    if (tab == 0) Row(Modifier.padding(vertical = 9.dp)) {
                        Text("Parameter", Modifier.weight(1f), style = type.labelMedium)
                        Text("60 s", Modifier.width(56.dp), style = type.labelMedium)
                        Text("Now", Modifier.width(76.dp), textAlign = TextAlign.End, style = type.labelMedium)
                        Text("Min / Avg / Max", Modifier.width(100.dp), textAlign = TextAlign.End, style = type.labelMedium)
                    }
                    val now = clock()
                    LazyColumn(Modifier.weight(1f), state=listState) {
                        if (ids.isEmpty()) item { Text("Select parameters to display.") }
                        items(ids, key = { it }) { id ->
                            val signal = link.window.signals[id] ?: Signal(signalName(id))
                            val expiry = outputs.getValue(id).expiryMs
                            val status = when {
                                link.reconnecting -> "Reconnecting"
                                !link.active -> "Disconnected"
                                !connected -> "ECU offline"
                                else -> signal.status(now,expiry)
                            }
                            SignalRow(signal, tab == 1, now, status, id == "GEAR", expiry)
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RecordingClock(link, true)
                if (link.liveSession) TextButton(enabled = !link.stopping, onClick = {
                    link.mark("User marker")
                }) { Text("Mark · ${link.userMarkerCount}") }
            }
            link.captureProgress?.let { progress ->
                val now=clock()
                Text(progress.headline(now),style=type.titleSmall,
                    color=if (progress.missing(now).isEmpty()) colors.primary else colors.error)
                Text(progress.details(),style=type.bodySmall)
            }
            if (link.phoneStatus.isNotBlank()) Text(link.phoneStatus, style = type.bodySmall)
            if (link.quality.isNotBlank()) Text(link.quality, style = type.bodySmall)
            Text(if (link.reconnecting) "Scanner interrupted · retrying" else link.status,
                style = type.bodySmall, color = colors.onSurfaceVariant)
        } else if (link.lastSession.isNotBlank()) {
            Text(link.lastSession, color = colors.primary, style = type.bodySmall)
            if (BuildConfig.DIAGNOSTICS && panel.isEmpty() && link.taskTitle == "Diagnostic drive" &&
                link.cycle?.let { it.drive.isNotEmpty() && !it.complete } == true) {
                TextButton(onClick = diagnostics) { Text("Continue to after-drive scan") }
            }
        }
        Button(onClick = {
            if (panel.isNotEmpty()) panel = ""
            else if (link.recording) link.stopRecording()
            else if (android.os.Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notification.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else link.startRecording()
        }, enabled = panel.isNotEmpty() || (!link.pendingStart && !link.stopping && ((ready && !link.managingFiles) || link.recording)),
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 52.dp),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(containerColor =
                if (busy && panel.isEmpty()) colors.error else colors.primary)) {
            Text(when {
                panel.isNotEmpty() -> "Done"
                link.stopping -> "Saving…"
                link.pendingStart -> "Starting…"
                link.recording -> "Stop and save"
                else -> "Start recording"
            })
        }
    }
}

@Composable
internal fun RecordingSettings(link: AdapterLink, enabled: Boolean) {
    var denied by remember { mutableStateOf(false) }
    val gps = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        link.gpsEnabled = it[Manifest.permission.ACCESS_FINE_LOCATION] == true
        denied = !link.gpsEnabled
        link.saveOptions()
    }
    SectionLabel("Recording")
    if (BuildConfig.DIAGNOSTICS) FullCaptureSetting(link,enabled)
    ToggleRow("Vehicle measurements",link.vehicleEnabled,enabled && !link.fullHyundai) {
        link.vehicleEnabled = it
        link.saveOptions()
    }
    if (!link.vehicleEnabled) Text(if (link.hasPhoneInput)
        "Phone only · starting a recording disconnects the scanner." else "Select at least one source.")
    ToggleRow("GPS location", link.gpsEnabled, enabled) {
        if (it) gps.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        else { link.gpsEnabled = false; link.saveOptions() }
    }
    if (denied) Text("GPS logging requires precise location access.", color = colors.error)
    ToggleRow("Accelerometer", link.accelerometer, enabled) { link.accelerometer = it; link.saveOptions() }
    ToggleRow("Gyroscope", link.gyroscope, enabled) { link.gyroscope = it; link.saveOptions() }
    if (link.accelerometer || link.gyroscope) {
        ToggleRow("Compress motion files after saving", link.compressLogs, enabled) {
            link.compressLogs = it
            link.saveOptions()
        }
        Text("Motion sampling · lower rates use less storage")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (hz in listOf(10, 25, 50, 100)) {
                FilterChip(selected = link.motionHz == hz, enabled = enabled,
                    onClick = { link.motionHz = hz; link.saveOptions() }, label = { Text("$hz Hz") })
            }
        }
    }
    if (link.vehicleEnabled) {
        SectionLabel("Automation")
        val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        ToggleRow("Start when engine runs", link.autoStart, enabled) {
            link.autoStart = it
            link.saveOptions()
            if (it && android.os.Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ToggleRow("Stop after sustained zero RPM", link.autoEnd, enabled) { link.autoEnd = it; link.saveOptions() }
        if (link.autoEnd) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (minutes in listOf(1, 2, 5)) {
                FilterChip(selected = link.graceMinutes == minutes, enabled = enabled,
                    onClick = { link.graceMinutes = minutes; link.saveOptions() }, label = { Text("$minutes min") })
            }
        }
        Text("Auto-start tries the selected scanner when Dashboard or Live data opens and checks RPM once connected. Allow notifications for the Stop and save control.",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        ToggleRow("Reconnect automatically",link.reconnectEnabled,enabled) {
            link.reconnectEnabled = it
            link.saveOptions()
        }
        SectionLabel("Advanced")
        if (link.tuning != null) Text(
            when {
                link.fullHyundai -> "Full Hyundai capture overrides targeted selections."
                link.eon && link.compareEon -> "Hyundai comparison uses adaptive groups of up to three PIDs."
                link.tuning?.tune != null -> "Optimized polling for this vehicle and scanner."
                else -> "Automatic grouping · up to three PIDs per request."
            },
            style=MaterialTheme.typography.bodySmall)
        ToggleRow("Preserve raw ECU responses", link.fullHyundai || link.saveRaw, enabled && !link.fullHyundai) { link.saveRaw = it; link.saveOptions() }
    }
    InfoRow("Free storage", "%.1f GB".format(LocalContext.current.filesDir.usableSpace / 1e9))
    Text(if (enabled) "Live recordings continue with the screen off or another app open."
        else "Stop recording to change these settings.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ToggleRow(name: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        Switch(value, change, enabled = enabled)
    }
}

@Composable
private fun DisplayEditor(ids: List<String>, prefs: DisplayPrefs, graphs: Boolean, modifier: Modifier) {
    LazyColumn(modifier) {
        if (!graphs) item {
            TextButton(onClick = {
                prefs.order = emptyList()
                prefs.hidden = emptyList()
                prefs.pins = emptyList()
                prefs.selected = emptyList()
                prefs.save()
            }) { Text("Restore default order") }
            Text("Visible, pinned and explicitly enabled readings get priority. The Graphs tab prioritizes selected graphs.", style = MaterialTheme.typography.bodySmall)
        }
        items(ids, key = { it }) { id ->
            val name = signalName(id)
            if (graphs) ToggleRow(name, id in prefs.graphs, true) {
                prefs.graphs = prefs.graphs.toggle(id)
                prefs.save()
            } else Column {
                ToggleRow(name, id !in prefs.hidden, true) {
                    prefs.hidden = prefs.hidden.toggle(id)
                    prefs.selected = if (id in prefs.hidden) prefs.selected - id else (prefs.selected + id).distinct()
                    prefs.save()
                }
                Row {
                    TextButton(onClick = {
                        prefs.pins = prefs.pins.toggle(id)
                        prefs.save()
                    }) { Text(if (id in prefs.pins) "Unpin" else "Pin") }
                    for (step in listOf(-1, 1)) {
                        val i = ids.indexOf(id)
                        val j = i + step
                        IconButton(enabled = j in ids.indices && ((id in prefs.pins) == (ids[j] in prefs.pins)),
                            onClick = {
                                prefs.order = ids.toMutableList().apply { add(j, removeAt(i)) }
                                prefs.save()
                            }) {
                            ToolIcon(if (step < 0) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
                                "Move $name " + if (step < 0) "up" else "down", tint = LocalContentColor.current)
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

private fun Double.short() = "%.2f".format(Locale.US, this).trimEnd('0').trimEnd('.')

@Composable
private fun SignalRow(signal: Signal, full: Boolean, now: Long, status: String?, gear: Boolean, expiry: Long) {
    val type = MaterialTheme.typography
    val value = signal.current.toDoubleOrNull()?.takeIf { status == null }?.short()
    val mean = if (gear) "—" else signal.average?.short() ?: "—"
    val low = signal.low?.short() ?: "—"
    val high = signal.high?.short() ?: "—"
    if (full || (value == null && signal.count == 0L)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Text(signal.name, color = colors.onSurfaceVariant)
            Text(if (value != null) "$value ${signal.unit}" else status ?: signal.current,
                style = if (value != null) type.headlineSmall else type.bodyMedium)
            if (full && signal.points.isNotEmpty()) {
                Trace(signal.points, now, expiry, Modifier.fillMaxWidth().height(118.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("−60 s", style = type.bodySmall)
                    Text(if (gear) "Min $low · Max $high" else "Min $low · Avg $mean · Max $high", style = type.bodySmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    Text("Now", style = type.bodySmall)
                }
            }
        }
    } else Row(Modifier.fillMaxWidth().heightIn(min = 65.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(signal.name, style = type.bodyMedium)
            Text(status ?: signal.unit, color = if (status == null) colors.onSurfaceVariant else colors.error, style = type.bodySmall)
        }
        Trace(signal.points, now, expiry, Modifier.width(56.dp).height(26.dp))
        Text(value ?: "—", Modifier.width(76.dp), style = type.titleLarge, textAlign = TextAlign.End)
        Text("$low\n$mean\n$high", Modifier.width(100.dp), colors.onSurfaceVariant,
            style = type.bodySmall, textAlign = TextAlign.End)
    }
}

@Composable
private fun Trace(points: List<TrendPoint>, now: Long, expiry: Long, modifier: Modifier) {
    Canvas(modifier) {
        val end = maxOf(now, points.lastOrNull()?.ms ?: now)
        val recent = points.dropWhile { end - it.ms > 60000 }
        val low = recent.minOfOrNull { it.value } ?: return@Canvas
        val range = recent.maxOf { it.value } - low
        var previous: Offset? = null
        var lastMs = 0L
        recent.forEach { p ->
            val y = if (range == 0.0) 0.5f else ((p.value - low) / range).toFloat()
            val pos = Offset(size.width * (1 - (end - p.ms) / 60000f), size.height * (0.92f - 0.84f * y))
            if (p.ms-lastMs <= expiry) previous?.let { drawLine(colors.primary, it, pos, 1.5.dp.toPx()) }
            lastMs = p.ms
            previous = pos
        }
        previous?.let { drawCircle(colors.primary, 2.dp.toPx(), it) }
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

@Composable
internal fun RawReplies(window: LiveWindow, modifier: Modifier) {
    val rows = window.raw
    LazyColumn(modifier) {
        items(rows) { tx ->
            Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                Text("${timeFormat.format(tx.utc)}   ${tx.command}   ${tx.endMs - tx.startMs} ms",
                    color = colors.primary, style = MaterialTheme.typography.bodyMedium)
                Text(tx.raw.trim().replace('\r', '\n'), fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall)
                Text(tx.samples.map { it.quality }.distinct().joinToString(), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

@Composable
internal fun FullCaptureSetting(link: AdapterLink, enabled: Boolean) {
    ToggleRow("Full Hyundai capture",link.fullHyundai,enabled,link::setFullCapture)
    if (link.fullHyundai) Text("Eon only · raw replies on. Start while parked. Wait for 8/8 recent and the two blank probes. If identity fails, only standard OBD is recorded.",
        style=MaterialTheme.typography.bodySmall)
}

package com.avirup.elmobdscanner

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalView

private enum class Destination(val title: String, val icon: Int) {
    Dashboard("Dashboard", R.drawable.ic_gauge),
    Live("Live data", R.drawable.ic_activity),
    Diagnostics("Diagnostics", R.drawable.ic_scan_line),
    Recordings("Recordings", R.drawable.ic_files),
    Vehicle("Vehicle", R.drawable.ic_car_front),
    Settings("Settings", R.drawable.ic_settings)
}

private class Panel(val title: String, val note: String, val button: String,
                    val secondary: Boolean = false, val run: () -> Unit)

private fun connection(link: AdapterLink, access: () -> Unit, settings: () -> Unit,
                       choose: () -> Unit): Panel = with(link) {
    val name = selected?.label?.substringBeforeLast(" · ").orEmpty()
    when {
        reconnecting -> Panel("Reconnecting", "Recording paused", "View", run = choose)
        needsAccess -> Panel("Access needed", "Nearby devices", "Allow", run = access)
        !bluetoothAvailable -> Panel("No Bluetooth", "Unavailable on this phone", "Refresh", run = ::refresh)
        !bluetoothOn -> Panel("Bluetooth off", "Turn on to connect", "Settings", run = settings)
        !active && devices.isEmpty() -> Panel("No paired devices", "Pair your scanner", "Pair", run = settings)
        selected == null -> Panel("Select scanner", "Bluetooth on", "Choose", run = choose)
        !active && failure != null -> Panel("Disconnected", "Check power on $name", "Reconnect", run = ::connect)
        !active -> Panel("Disconnected", "$name paired", "Connect", run = ::connect)
        recording || pendingStart -> Panel(if (ecuResponding) "Connected" else "ECU silent", if (stopping) "Saving…" else taskTitle, "View", run = choose)
        reply.isBlank() -> Panel("Connecting", name, "Cancel", true) { disconnect() }
        scanning -> Panel("Scanner linked", "Checking ECU…", "Cancel", true) { disconnect() }
        !ecuResponding -> Panel("Scanner linked", "ECU not responding", "Retry ECU", run = ::retryDiscovery)
        else -> Panel("Connected", when (engineRunning) {
            true -> "Engine running"
            false -> "Engine stopped"
            null -> "ECU responding"
        }, "Disconnect", true) { disconnect() }
    }
}

@Composable
private fun ConnectionPanel(link: AdapterLink, panel: Panel, details: () -> Unit) {
    val type = MaterialTheme.typography
    Surface(shape = MaterialTheme.shapes.large, color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(17.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(panel.title, style = type.headlineSmall)
                    Text(panel.note, Modifier.padding(top = 4.dp), colors.onSurfaceVariant, style = type.bodySmall)
                }
                Action(panel.button, panel.secondary, panel.run)
            }
            Spacer(Modifier.height(24.dp))
            val linked = link.active && link.reply.isNotBlank()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stage("Bluetooth", R.drawable.ic_bluetooth, link.bluetoothOn)
                HorizontalDivider(Modifier.weight(1f).padding(bottom = 24.dp),
                    color = if (linked) colors.primary else colors.outline)
                val name = link.selected?.label?.substringBeforeLast(" · ") ?: "Scanner"
                Stage(name, R.drawable.ic_cable, linked)
                HorizontalDivider(Modifier.weight(1f).padding(bottom = 24.dp),
                    color = if (link.ecuResponding) colors.primary else colors.outline)
                Stage("ECU", R.drawable.ic_cpu, link.ecuResponding)
            }
        }
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = details)
        .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        val protocol = when {
            !link.ecuResponding -> "Connection details"
            link.protocol.startsWith(CAN_6) -> "CAN 11-bit · 500 kbps"
            else -> link.protocol
        }
        Text(protocol, Modifier.weight(1f), colors.onSurfaceVariant, style = type.bodySmall)
        if (link.recording) RecordingClock(link, false)
        else Text("Logger idle", color = colors.onSurfaceVariant, style = type.bodySmall)
        ToolIcon(R.drawable.ic_chevron_right, "Connection details", 19, colors.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
private fun Stage(name: String, icon: Int, ready: Boolean) {
    val color = if (ready) colors.primary else colors.onSurfaceVariant
    Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ToolIcon(icon, if (ready) "Ready" else "Waiting", tint = color)
        Text(name, Modifier.padding(top = 6.dp), color, style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
private fun Tiles(order: List<Destination>, open: (Destination) -> Unit) {
    val type = MaterialTheme.typography
    val large = LocalDensity.current.fontScale > 1.2f
    BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = 10.dp)) {
        val columns = if (large || maxWidth < 286.dp) 1 else 2
        val height = ((maxHeight - 4.dp) / ((order.size + columns - 1) / columns)).coerceIn(88.dp, 124.dp)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            order.chunked(columns).forEachIndexed { index, pair ->
                if (index > 0) HorizontalDivider()
                Row(Modifier.height(IntrinsicSize.Min)) {
                    pair.forEachIndexed { i, tile ->
                        if (i > 0) VerticalDivider()
                        Column(Modifier.weight(1f).heightIn(min = height)
                            .clickable(role = Role.Button) { open(tile) }.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            ToolIcon(tile.icon, size = 31)
                            Spacer(Modifier.height(7.dp))
                            Text(tile.title, style = type.titleLarge, textAlign = TextAlign.Center)

                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Launcher(version: String, link: AdapterLink, requestAccess: () -> Unit, settings: () -> Unit) {
    OldFilesNotice(link) { OlderDetailsQuestion(link) }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    fun migrate(value: String) = when (value) {
        "Trips", "Reports" -> "Recordings"
        "Experimental", "Tests" -> "Diagnostics"
        else -> value
    }
    var order by remember {
        val stored = prefs.getString("tiles", "").orEmpty().split(",").map(::migrate)
        val tiles = Destination.entries.filter { BuildConfig.DIAGNOSTICS || it != Destination.Diagnostics }
        mutableStateOf((stored.mapNotNull { key -> tiles.find { it.name == key } } + tiles).distinct())
    }
    val garage = link.garages.garage
    val gears = link.garages.usable?.gears.orEmpty()
    LaunchedEffect(garage.id, gears, link.active, link.tuning) { link.window.calibrate(parseRatios(gears).orEmpty()) }
    val destinations = listOf("Home", "Dashboard", "Live data", "Recordings", "Vehicle") + if (BuildConfig.DIAGNOSTICS) listOf("Diagnostics") else emptyList()
    var startup by remember { mutableStateOf(prefs.getString("startup", "Home")?.let(::migrate)?.takeIf { it in destinations } ?: "Home") }
    var awake by remember { mutableStateOf(prefs.getBoolean("awake", true)) }
    var screen by rememberSaveable { mutableStateOf(if (link.recording) link.taskScreen else startup) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var origin by rememberSaveable { mutableStateOf("Home") }
    var selectedRecording by rememberSaveable { mutableStateOf("") }
    var exportSequence by rememberSaveable { mutableStateOf(false) }
    // Kept here so that opening a recording returns to the page that linked it.
    val diagnosticPages = rememberSaveable(saver = DiagnosticNavigation.Saver) { DiagnosticNavigation() }
    fun review(name: String, export: Boolean) {
        origin = screen
        selectedRecording = name
        exportSequence = export
        link.clearExportStatus()
        screen = "Recordings"
    }
    val recordings = { review("", false) }
    val panel = connection(link, requestAccess, settings) {
        screen = if (link.recording || link.pendingStart) link.taskScreen else "Select scanner"
    }
    val view = LocalView.current
    DisposableEffect(link.recording, link.scanning, screen, awake, view) {
        view.keepScreenOn = link.recording || link.scanning || (awake && screen in listOf("Live data", "Dashboard"))
        onDispose { view.keepScreenOn = false }
    }
    val home = { screen = "Home" }
    val type = MaterialTheme.typography
    BackHandler(screen != "Home" || choosing) { if (screen == "Home") choosing = false else home() }
    val choose = {
        screen = "Home"
        choosing = true
    }
    if (screen != "Vehicle" && !(screen == "Home" && choosing)) CarQuestion(link, choose)
    val launch: (Destination) -> Unit = {
        when {
            it == Destination.Recordings -> recordings()
            link.diagnostics.active -> screen = "Diagnostics"
            it == Destination.Dashboard && (!link.recording || link.liveSession) && !link.pendingStart -> screen = "Dashboard"
            link.recording || link.pendingStart -> screen = link.taskScreen
            else -> screen = it.title
        }
    }
    LaunchedEffect(link.diagnostics.active, screen) {
        if (link.diagnostics.active && screen != "Diagnostics" && screen != "Recordings") screen = "Diagnostics"
    }
    key(screen) {
        if (screen == "Dashboard") {
            Dashboard(link, garage, home)
        } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
            if (screen == "Home") {
                Row(Modifier.heightIn(min = 80.dp), verticalAlignment = Alignment.CenterVertically) {
                    VehicleIdentity(garage, choosing) { choosing = !choosing }
                    IconButton(onClick = { screen = "Settings" }) {
                        ToolIcon(R.drawable.ic_sliders_horizontal, "Launcher settings")
                    }
                }
                if (choosing) ChooseVehicle(link, Modifier.weight(1f)) { choosing = false }
                else {
                    CarMark(link) { screen = "Vehicle" }
                    ConnectionPanel(link, panel) { screen = if (link.recording || link.pendingStart) link.taskScreen else "Connection" }
                    Tiles(order, launch)
                }
            } else if (screen == "Recordings") {
                HistoryScreen(link, origin, garage, selectedRecording, exportSequence) { screen = origin }
            } else if (screen == "Diagnostics") {
                if (BuildConfig.DIAGNOSTICS) DiagnosticWorkspace(link, diagnosticPages, home, ::review) { screen = "Live data" } else LaunchedEffect(Unit) { home() }
            } else if (screen == "Live data") {
                LiveData(link, home, recordings) {
                    diagnosticPages.reset(DiagnosticPage.Vehicle)
                    screen = "Diagnostics"
                }
            } else {
                Row(Modifier.heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = home) { ToolIcon(R.drawable.ic_arrow_left, "Home") }
                    Text(screen, Modifier.weight(1f), style = type.headlineSmall)
                    ToolIcon(R.drawable.ic_bluetooth, panel.title,
                        tint = if (link.active) colors.primary else colors.onSurfaceVariant)
                }
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                    when (screen) {
                        "Select scanner" -> {
                            SectionLabel("Paired devices")
                            if (link.needsAccess || !link.bluetoothOn) {
                                Action(panel.button, onClick = panel.run)
                            } else {
                                link.devices.forEach { device ->
                                    TextButton(onClick = { link.select(device); home() },
                                        modifier = Modifier.fillMaxWidth()) {
                                        Text(device.label, Modifier.weight(1f))
                                        if (link.selected == device) Text("Selected")
                                    }
                                }
                                Action("Pair new device", true, settings)
                            }
                        }
                        "Vehicle" -> VehicleScreen(link, choose)
                        "Settings" -> {
                            SectionLabel("Startup and display")
                            PreferenceMenu("Open on launch", startup, destinations) {
                                startup = it
                                prefs.edit().putString("startup", it).apply()
                            }
                            ToggleRow("Keep Live data and Dashboard awake", awake, true) {
                                awake = it
                                prefs.edit().putBoolean("awake", it).apply()
                            }
                            Text("Recording and parked tests always keep the display awake.", style = type.bodySmall,
                                color = colors.onSurfaceVariant)
                            SectionLabel("Recording defaults")
                            var showOptions by rememberSaveable { mutableStateOf(false) }
                            TestRow("Recording options", expanded = showOptions) {
                                showOptions = !showOptions
                            }
                            if (showOptions) RecordingSettings(link, !link.recording && !link.pendingStart)
                            SectionLabel("Storage")
                            InfoRow("Saved recordings", link.sessions.count(::isRecording).toString())
                            InfoRow("Free space", "%.1f GB".format(context.filesDir.usableSpace / 1e9))
                            SectionLabel("Vehicle files")
                            var sources by rememberSaveable { mutableStateOf(false) }
                            TestRow("Sources and licences", "${link.vehicles.list?.vehicles.orEmpty().size} files", sources) { sources = !sources }
                            if (sources) FileSources(link)
                            SectionLabel("Home screen")
                            var sorting by rememberSaveable { mutableStateOf(false) }
                            TestRow("Arrange shortcuts", order.take(2).joinToString(" · ") { it.title } + " …", sorting) {
                                sorting = !sorting
                            }
                            if (sorting) {
                                order.forEachIndexed { index, tile ->
                                    Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                                        ToolIcon(tile.icon)
                                        Text(tile.title, Modifier.weight(1f).padding(start = 12.dp))
                                        for (step in listOf(-1, 1)) {
                                            val next = index + step
                                            val up = step < 0
                                            IconButton(enabled = next in order.indices, onClick = {
                                                order = order.toMutableList().apply { add(next, removeAt(index)) }
                                                prefs.edit().putString("tiles", order.joinToString(",") { it.name }).apply()
                                            }) {
                                                ToolIcon(if (up) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
                                                    "Move ${tile.title} " + if (up) "up" else "down",
                                                    tint = LocalContentColor.current)
                                            }
                                        }
                                    }
                                    HorizontalDivider()
                                }
                                TextButton(onClick = {
                                    order = Destination.entries.filter { it.title in destinations }
                                    prefs.edit().remove("tiles").apply()
                                }) { Text("Restore original tile order") }
                            }
                            SectionLabel("ELMOBDScanner · $version")
                            Text("Alpha 30H build", style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                        else -> {
                            SectionLabel(panel.title)
                            Text(panel.note)
                            if (!link.active) link.failure?.let { Text(it, color = colors.error) }
                            InfoRow("Bluetooth", when {
                                link.needsAccess -> "Permission required"
                                !link.bluetoothAvailable -> "Unavailable"
                                link.bluetoothOn -> "On"
                                else -> "Off"
                            })
                            InfoRow("Scanner", link.selected?.label ?: "None selected")
                            InfoRow("ECU", when {
                                link.ecuResponding -> "Responding"
                                link.scanning -> "Checking"
                                else -> "No connection"
                            })
                            if (link.ecuResponding) {
                                InfoRow("Protocol", link.protocol)
                                InfoRow("Supported PIDs", link.targets.size.toString())
                            }
                            if (link.active) {
                                Text("Live recordings from Dashboard or Live data continue in the background.", Modifier.padding(vertical = 12.dp),
                                    colors.onSurfaceVariant, style = type.bodySmall)
                                if (!link.scanning && link.reply.isNotBlank() && !link.ecuResponding)
                                    TextButton(onClick = { link.disconnect(); home() }) { Text("Disconnect") }
                            } else if (link.needsAccess) {
                                TextButton(onClick = settings) { Text("App permissions") }
                            } else if (link.bluetoothOn && link.selected != null) {
                                TextButton(onClick = { screen = "Select scanner" }) { Text("Change scanner") }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Match the centres of the visible glyphs, excluding each font's ascent and leading.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowScope.VehicleIdentity(garage: Garage, open: Boolean, toggle: () -> Unit) {
    val type = MaterialTheme.typography
    val resources = LocalContext.current.resources
    val density = LocalDensity.current
    @Composable
    fun label(value: String, font: Int, style: TextStyle, modifier: Modifier, muted: Boolean) {
        val centre = remember(value, density, style, font) {
            val bounds = android.graphics.Rect()
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                typeface = resources.getFont(font)
                textSize = with(density) { style.fontSize.toPx() }
                getTextBounds(value, 0, value.length, bounds)
            }
            bounds.centerY()
        }
        Text(value, modifier.alignBy { it[FirstBaseline] + centre },
            color = if (muted) colors.onSurfaceVariant else colors.onSurface,
            style = style, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
    Row(Modifier.weight(1f).heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = "choose a vehicle", onClick = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        if (!garage.chosen) Text("Choose your vehicle", Modifier.weight(1f, fill = false), style = type.headlineSmall)
        // The number moves below the name when both do not fit.
        else FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            label(garage.title, R.font.barlow_semibold, type.headlineLarge, Modifier, false)
            if (garage.plate.isNotEmpty()) label(garage.plate, R.font.barlow_medium, type.bodyLarge, Modifier, true)
        }
        Box(Modifier.padding(start = 8.dp).rotate(if (open) -90f else 90f)) {
            ToolIcon(R.drawable.ic_chevron_right, if (open) "Close the vehicle list" else "Open the vehicle list", 20, colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PreferenceMenu(title: String, value: String, choices: List<String>, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Box {
            TextButton(onClick = { expanded = true }) { Text("$value  ▾") }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                choices.forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = {
                        expanded = false
                        select(option)
                    })
                }
            }
        }
    }
}

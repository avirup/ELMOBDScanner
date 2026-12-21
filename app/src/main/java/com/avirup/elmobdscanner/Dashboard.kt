package com.avirup.elmobdscanner

import android.Manifest
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.zIndex
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun Dashboard(link: AdapterLink, garage: Garage, home: () -> Unit) {
    val activity = LocalContext.current as Activity
    val prefs = remember { activity.getSharedPreferences("dashboard", 0) }
    var style by remember { mutableStateOf(DashStyle.entries.find { it.name == prefs.getString("style", "") } ?: DashStyle.Digital) }
    var orientation by remember { mutableIntStateOf(prefs.getInt("orientation", 0).coerceIn(0,2)) }
    val orientations = listOf("Portrait", "Landscape", "Automatic")
    val vehicleKey = link.tuning?.pair?.vehicleId ?: garage.plate.takeIf { it.isNotBlank() }
    val ratioKey = vehicleKey?.let { "verified-ratios-$it" }
    var ratioText by remember(ratioKey, link.active) {
        mutableStateOf(ratioKey?.let { prefs.getString(it, "") }.orEmpty())
    }
    val ratios = remember(ratioText) { parseRatios(ratioText) ?: emptyList() }
    var menu by remember { mutableStateOf(false) }
    var calibrate by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    val now = clock()
    val allowed = link.stationaryForEdit(now)
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        link.startRecording()
    }
    DisposableEffect(link) {
        link.viewLive(true)
        onDispose {
            link.viewLive(false)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    LaunchedEffect(orientation) {
        activity.requestedOrientation = when (orientation) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    LaunchedEffect(allowed) {
        if (!allowed) {
            edit = false
            calibrate = false
        }
    }
    val accent = Color(style.accent)
    val bg = when(style) {
        DashStyle.Classic -> Color(0xFF090F16)
        DashStyle.Sport -> Color(0xFF0D0E12)
        else -> Color(0xFF071516)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(bg).safeDrawingPadding().padding(horizontal = 10.dp)) {
        val wide = maxWidth > maxHeight
        val grid = remember(wide) { DashGrid(wide) }
        val layoutKey = "${style.name}-$wide"
        var layout by remember(layoutKey) {
            mutableStateOf(grid.decode(prefs.getString(layoutKey,null), style))
        }
        val choices = remember(link.selectable, ratios, link.active) {
            Metric.entries.filter { it.available(link.selectable, ratios.isNotEmpty(), !link.active) }
        }
        LaunchedEffect(layout, choices) {
            val widgets = layout.map { it.metric }.filter { it in choices }
            link.dashboardPreview(widgets.flatMap { it.dependencies }.toSet() + "010D")
        }
        var selected by remember(layoutKey, edit) { mutableIntStateOf(-1) }
        var message by remember(layoutKey, edit) { mutableStateOf("") }
        val undo = remember(layoutKey, edit) { mutableStateListOf<List<Tile>>() }
        fun save(next: List<Tile>, checkpoint: Boolean = true) {
            if (checkpoint && next != layout) {
                if (undo.size == 25) undo.removeAt(0)
                undo.add(layout)
            }
            layout = next
            prefs.edit().putString(layoutKey, next.joinToString(";") { it.encode() }).apply()
            message = ""
        }
        BackHandler(edit) { edit = false }
        val latestAllowed by rememberUpdatedState(allowed)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (edit) edit = false else home() }) { ToolIcon(R.drawable.ic_arrow_left, "Back") }
                if (edit) {
                    TextButton(onClick = {
                        val tile = grid.space(layout)
                        if (tile == null) message = "Shrink or remove a widget first"
                        else selected = layout.size
                    }) { Text("+ Add") }
                    TextButton(onClick = { selected = -2 }) { Text("Reset") }
                    TextButton(enabled = undo.isNotEmpty(), onClick = {
                        save(undo.removeAt(undo.lastIndex), false)
                    }) { Text("Undo") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { edit = false }) { Text("Done") }
                } else {
                    Box(Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth().clickable { menu = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(garage.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                                    modifier = Modifier.weight(1f,fill=false), overflow = TextOverflow.Ellipsis)
                                Text("  " + garage.plate, color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            val status = when {
                                link.reconnecting -> "Retrying"
                                link.scanning -> "Scanning"
                                link.ecuResponding && link.active -> "OBD"
                                else -> "Offline"
                            }
                            Text("$status · ${style.title} ▾", color = accent, maxLines = 1,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DashStyle.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(if (option == style) "✓ ${option.title}" else option.title) }, onClick = {
                                    style = option
                                    prefs.edit().putString("style", style.name).apply()
                                    menu = false
                                })
                            }
                            HorizontalDivider()
                            orientations.forEachIndexed { i, label ->
                                DropdownMenuItem(text = { Text(if (i == orientation) "✓ $label" else label) }, onClick = {
                                    orientation = i
                                    prefs.edit().putInt("orientation", i).apply()
                                    menu = false
                                })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(enabled = allowed, text = { Text("Gear calibration") }, onClick = {
                                calibrate = true; menu = false
                            })
                            DropdownMenuItem(enabled = allowed, text = { Text("Edit widgets") }, onClick = {
                                edit = true; menu = false
                            })
                            if (!allowed) Text("Edit offline or when stopped\nwith recording off.",
                                Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (link.liveSession) RecordingClock(link,false)
                    TextButton(enabled = !link.stopping && !link.pendingStart && !link.managingFiles &&
                        (link.liveSession || (link.active && link.ecuResponding && !link.scanning)),
                        onClick = {
                            if (link.liveSession) link.stopRecording()
                            else if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else link.startRecording()
                        }) {
                        Text(if (link.liveSession) "Stop" else "Record", color = if (link.liveSession) colors.error else LocalContentColor.current)
                    }
                    if (!link.liveSession) IconButton(onClick = { menu = true }) {
                        ToolIcon(R.drawable.ic_sliders_horizontal, "Dashboard options", tint = accent)
                    }
                }
            }
            HorizontalDivider()
            if (edit) Text(message.ifEmpty { "Tap to edit · Drag to move or resize at corner" },
                style = MaterialTheme.typography.bodySmall, color = accent, maxLines = 1)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val cw = maxWidth / grid.cols
                val ch = maxHeight / grid.rows
                if (edit) Canvas(Modifier.fillMaxSize()) {
                    for (row in 1 until grid.rows) for (col in 1 until grid.cols)
                        drawCircle(accent.copy(alpha=.42f), 1.dp.toPx(), Offset(cw.toPx()*col,ch.toPx()*row))
                }
                layout.forEachIndexed { i, tile ->
                    key(i, tile, edit) {
                        var delta by remember { mutableStateOf(Offset.Zero) }
                        var resize by remember { mutableStateOf(false) }
                        val latest by rememberUpdatedState(layout)
                        val density = androidx.compose.ui.platform.LocalDensity.current
                        fun candidate(): Tile = with(density) {
                            val dx = (delta.x / cw.toPx()).roundToInt()
                            val dy = (delta.y / ch.toPx()).roundToInt()
                            if (resize) tile.copy(w = (tile.w+dx).coerceIn(3, grid.cols-tile.x),
                                h = (tile.h+dy).coerceIn(2, grid.rows-tile.y))
                            else tile.copy(x = (tile.x+dx).coerceIn(0,grid.cols-tile.w),
                                y = (tile.y+dy).coerceIn(0,grid.rows-tile.h))
                        }
                        val dragging = delta != Offset.Zero
                        val target = if (dragging) candidate() else tile
                        val preview = if (dragging) grid.change(layout,i,target) else layout
                        val shown = preview?.get(i) ?: target
                        val edge = if (preview == null) colors.error else accent
                        val gesture = if (!edit) Modifier else Modifier
                            .border(1.dp, edge.copy(alpha = .55f))
                            .clickable { selected = i }
                            .pointerInput(cw,ch) {
                                detectDragGestures(onDragStart = { p ->
                                    resize = p.x >= size.width-32.dp.toPx() && p.y >= size.height-32.dp.toPx()
                                    message = ""
                                }, onDragCancel = { delta = Offset.Zero; message = "" }, onDragEnd = {
                                    val next = grid.change(latest,i,candidate())
                                    if (latestAllowed && next != null) save(next)
                                    else message = "Space occupied · shrink a neighbour first"
                                    delta = Offset.Zero
                                }) { event, amount ->
                                    event.consume()
                                    delta += amount
                                    val proposed = candidate()
                                    val result = grid.change(latest,i,proposed)
                                    message = when {
                                        result == null -> "Space occupied"
                                        result[i] != proposed || latest.indices.any { it != i && result[it] != latest[it] } -> "Swap widgets"
                                        else -> "${tile.metric.label} · ${proposed.w} × ${proposed.h}"
                                    }
                                }
                            }
                        // Keep the touch target fixed while the snapped outline follows the finger.
                        if (dragging) Box(Modifier.offset(cw*shown.x,ch*shown.y).size(cw*shown.w,ch*shown.h)
                            .zIndex(2f).padding(2.dp).background(edge.copy(alpha=.18f)).border(2.dp,edge))
                        Box(Modifier.offset(cw*tile.x,ch*tile.y).size(cw*tile.w,ch*tile.h)
                            .padding(2.dp).then(gesture)) {
                            InstrumentFace(tile,style,link,garage,ratios,now,Modifier.fillMaxSize())
                            if (edit) Canvas(Modifier.align(Alignment.BottomEnd).size(24.dp)) {
                                for (v in listOf(.28f,.58f)) drawLine(accent,
                                    Offset(size.width*v,size.height*.86f),Offset(size.width*.86f,size.height*v),2.dp.toPx())
                            }
                            else if (tile.kind != Instrument.Dial && tile.y > 0)
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .7f))
                        }
                    }
                }
            }
        }
        if (edit && allowed && selected in 0..layout.size) {
            val index = selected
            val initial = layout.getOrNull(index) ?: grid.space(layout)
            if (initial != null) WidgetSettings(initial, choices, index < layout.size && layout.size > 1, { selected = -1 }) { changed ->
                save(layout.toMutableList().apply {
                    if (changed == null) removeAt(index) else if (index == size) add(changed) else set(index, changed)
                })
                selected = -1
            }
        }
        if (edit && allowed && selected == -2) AlertDialog(onDismissRequest = { selected = -1 },
            title = { Text("Reset this layout?") }, text = { Text("Restore ${style.title} in this orientation.") },
            confirmButton = { TextButton(onClick = { save(grid.preset(style)); selected = -1 }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { selected = -1 }) { Text("Cancel") } })
    }
    if (calibrate && allowed) {
        var text by remember(ratioKey) { mutableStateOf(ratioText.ifBlank { prefs.getString("verified-ratios-${garage.plate}",prefs.getString("ratios", "")).orEmpty() }) }
        AlertDialog(onDismissRequest = { calibrate = false }, title = { Text("Gear calibration") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Enter verified RPM per km/h for ${garage.plate.ifBlank { garage.name }}, starting with first gear. Leave blank to disable.")
                OutlinedTextField(text, { text = it }, label = { Text("Ratios, separated by commas") })
                if (ratioKey == null) Text("Without a VIN or registration, ratios apply only while this dashboard is open.")
                Text("Gear appears only when two recent RPM and speed readings agree. Verify any previous ratios before saving.")
            } }, confirmButton = {
                TextButton(enabled = text.isBlank() || parseRatios(text) != null, onClick = {
                    ratioText = text
                    if (ratioKey != null) prefs.edit().putString(ratioKey, text).apply()
                    calibrate = false
                }) { Text("Save") }
            }, dismissButton = { TextButton(onClick = { calibrate = false }) { Text("Cancel") } })
    }
}

@Composable
private fun WidgetSettings(tile: Tile, choices: List<Metric>, removable: Boolean, close: () -> Unit, apply: (Tile?) -> Unit) {
    var draft by remember { mutableStateOf(tile) }
    var menu by remember { mutableIntStateOf(0) }
    val tints = listOf("Follow layout", "Mint", "Amber", "Ice blue")
    AlertDialog(onDismissRequest = close, title = { Text("Widget") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Reading", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            SearchPicker(draft.metric.label, choices, {
                listOf(it.label, it.unit, it.command).filter(String::isNotEmpty).joinToString(" · ")
            }) { m -> draft = draft.copy(metric=m,kind=if (m.numeric) draft.kind else Instrument.Number) }
            HorizontalDivider()
            if (draft.metric.numeric) Box {
                TestRow(draft.kind.title, "Display") { menu = 2 }
                DropdownMenu(menu == 2, { menu = 0 }) {
                    Instrument.entries.forEach { kind ->
                        DropdownMenuItem(text = { Text(kind.title) }, onClick = { draft = draft.copy(kind=kind); menu=0 })
                    }
                }
            }
            Box {
                TestRow(tints[draft.tint], "Accent") { menu = 3 }
                DropdownMenu(menu == 3, { menu = 0 }) {
                    tints.forEachIndexed { i, name ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { draft = draft.copy(tint=i); menu=0 })
                    }
                }
            }
            if (draft.metric !in choices) Text("Unavailable. Select another reading to replace this widget.")
            if (removable) TextButton( onClick = { apply(null) }) { Text("Remove widget",color=colors.error) }
        }
    }, confirmButton = { TextButton(enabled = draft.metric in choices, onClick = { apply(draft) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

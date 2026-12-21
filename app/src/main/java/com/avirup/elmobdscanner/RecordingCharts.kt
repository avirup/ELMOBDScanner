package com.avirup.elmobdscanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val amber = Color(0xFFFFC377)
private fun seconds(t: Float) = "%.2f".format(Locale.US, t).trimEnd('0').trimEnd('.')
private fun value(v: Double?) = v?.let { number(it) } ?: "—"

@Composable
private fun readSeries(file: File): RecordedSeries? {
    val result by produceState<Result<RecordedSeries>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { loadSeries(file) } }
    }
    if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else if (result?.isFailure == true) Text("Unable to read this recording.")
    return result?.getOrNull()
}

@Composable
internal fun <T> SearchPicker(label: String, choices: List<T>, text: (T) -> String, select: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, contentPadding = PaddingValues(0.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        ToolIcon(R.drawable.ic_sliders_horizontal, "Choose", 20, colors.primary)
    }
    if (open) {
        var query by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { open = false }, confirmButton = {
            TextButton(onClick = { open = false }) { Text("Close") }
        }, text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Search") })
                val matches = choices.filter { text(it).contains(query.trim(), true) }
                if (matches.isEmpty()) Text("No matches", Modifier.padding(vertical = 16.dp))
                key(query) { LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(matches) {
                        TestRow(text(it)) { select(it); open = false }
                    }
                } }
            }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Interval(label: String, data: RecordedSeries, range: ClosedFloatingPointRange<Float>,
                     change: (ClosedFloatingPointRange<Float>) -> Unit) {
    var edit by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = { edit = true }) { Text("${seconds(range.start)} – ${seconds(range.endInclusive)} s") }
        TextButton(onClick = { change(0f..data.duration) }) { Text("Full") }
    }
    RangeSlider(value = range, onValueChange = { if (it.start < it.endInclusive) change(it) },
        valueRange = 0f..data.duration)
    if (edit) {
        var left by remember { mutableStateOf(range.start.toString()) }
        var right by remember { mutableStateOf(range.endInclusive.toString()) }
        val l = left.toFloatOrNull() ?: Float.NaN
        val r = right.toFloatOrNull() ?: Float.NaN
        AlertDialog(onDismissRequest = { edit = false }, title = { Text("Seconds from recording start") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    OutlinedTextField(left, { left = it }, label = { Text("Start") }, keyboardOptions = keyboard)
                    OutlinedTextField(right, { right = it }, label = { Text("End") }, keyboardOptions = keyboard)
                    Text("Available range 0–${data.duration} s")
                    data.events.forEach { Text("${seconds(it.seconds)} s · ${it.label}") }
                }
            }, confirmButton = {
                TextButton(enabled = l >= 0 && l < r && r <= data.duration,
                    onClick = { change(l..r); edit = false }) { Text("Apply") }
            }, dismissButton = { TextButton(onClick = { edit = false }) { Text("Cancel") } })
    }
}

private class Trace(val data: RecordedSeries, val range: ClosedFloatingPointRange<Float>, val color: Color) {
    val length = range.endInclusive - range.start
    fun samples(channel: Channel) = data.channels[channel].orEmpty().window(range)
}

@Composable
internal fun RecordingCharts(file: File, options: Map<File, String>, compare: Boolean) {
    var other by rememberSaveable { mutableStateOf(file.path) }
    val target = options.keys.find { it.path == other } ?: file
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        Text((if (compare) "A · " else "") + options[file], style = MaterialTheme.typography.titleMedium)
        val a = readSeries(file) ?: return@Column
        var start by rememberSaveable { mutableFloatStateOf(0f) }
        var end by rememberSaveable { mutableFloatStateOf(if (compare) a.duration / 2 else a.duration) }
        var choice by rememberSaveable { mutableStateOf("") }
        if (compare) SearchPicker("B · " + options[target], options.keys.toList(), { options.getValue(it) }) {
            if (other != it.path) {
                other = it.path
                start = 0f
                end = if (it == file) a.duration / 2 else a.duration
            }
        }
        val b = if (target == file) a else key(target) { readSeries(target) } ?: return@Column
        var from by rememberSaveable(other) { mutableFloatStateOf(if (target == file) b.duration / 2 else 0f) }
        var to by rememberSaveable(other) { mutableFloatStateOf(b.duration) }
        val traces = remember(a,b,start,end,from,to,compare) {
            buildList {
                add(Trace(a, start..end, colors.primary))
                if (compare) add(Trace(b, from..to, amber))
            }
        }
        var experimental by rememberSaveable { mutableStateOf(false) }
        val common = remember(a,b) { a.channels.keys.intersect(b.channels.keys) }
        if (common.any { it.quality != "valid" } || experimental)
            ToggleRow("Unverified signals", experimental, true) { experimental = it }
        val channels = remember(common, experimental) {
            common.filter { (it.quality != "valid") == experimental }
                .sortedBy { if (it.command == "010C") "" else it.signal }
        }
        if (channels.isEmpty()) {
            Text(if (compare) "No matching numeric signals. Choose another recording." else "No numeric readings in this group.")
            return@Column
        }
        val channel = channels.find { it.toString() == choice } ?: channels.first()
        SearchPicker(channel.label, channels, { it.label + " " + it.unit + " · " + it.quality }) { choice = it.toString() }
        if (channel.quality == "inferred") Text("Inferred from 2104 · 0 off · 1 on", color = amber)
        else if (channel.quality == "estimated") Text("Fuel estimate · recorded settings", color = amber)
        else if (experimental) Text("Unverified · ${channel.quality}", color = amber)
        var fraction by rememberSaveable { mutableFloatStateOf(.5f) }
        val span = traces.maxOf { it.length }
        fun zoom(scale: Float) {
            val anchor = fraction * span
            val next = zoomWindow(start, end, a.duration, anchor, scale)
            val relative = anchor + start - next.start
            start = next.start
            end = next.endInclusive
            if (compare) {
                val second = zoomWindow(from, to, b.duration, anchor, scale)
                from = second.start
                to = second.endInclusive
            }
            fraction = (relative / (if (compare) maxOf(end-start,to-from) else end-start)).coerceIn(0f,1f)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = traces.any { it.length > 1f }, onClick = { zoom(.5f) }) { Text("Zoom in") }
            TextButton(enabled = traces.any { it.length < it.data.duration }, onClick = { zoom(2f) }) { Text("Zoom out") }
            TextButton(onClick = {
                start = 0f; end = a.duration; from = 0f; to = b.duration; fraction = .5f
            }) { Text("Full span") }
        }
        key(channel) { Plot(traces, channel, compare, fraction) { fraction = it } }
        if (!compare && a.events.isNotEmpty()) {
            SearchPicker("Events · ${a.events.size}", a.events, { "${seconds(it.seconds)} s · ${it.label}" }) {
                val width = minOf(30f, a.duration)
                start = (it.seconds - width / 2).coerceIn(0f, a.duration - width)
                end = minOf(start + width, a.duration)
                fraction = ((it.seconds-start)/(end-start)).coerceIn(0f,1f)
            }
        }
        Text("Intervals use seconds from recording start. Tap a time to enter exact bounds.",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Interval(if (compare) "A" else "Interval", a, start..end) { start = it.start; end = it.endInclusive }
        if (compare) {
            Interval("B", b, from..to) { from = it.start; to = it.endInclusive }
            SectionLabel("Median readings")
            Row {
                Text("Parameter", Modifier.weight(2f))
                Text("A", Modifier.weight(1f), color = colors.primary)
                Text("B", Modifier.weight(1f), color = amber)
            }
            val rows by produceState<List<Triple<Channel, Double?, Double?>>?>(null, traces, channels) {
                value = null
                value = withContext(Dispatchers.Default) {
                    channels.map { Triple(it, traces[0].samples(it).medianValue(), traces[1].samples(it).medianValue()) }
                }
            }
            rows?.forEach { (key, x, y) ->
                Row(Modifier.padding(vertical = 10.dp)) {
                    Text("${key.signal} ${key.unit}\n${key.command} · ${key.source}", Modifier.weight(2f),
                        style = MaterialTheme.typography.bodySmall)
                    Text(value(x), Modifier.weight(1f), color = colors.primary)
                    Text(value(y), Modifier.weight(1f), color = amber)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun Plot(traces: List<Trace>, channel: Channel, compare: Boolean, fraction: Float, move: (Float) -> Unit) {
    val lines = remember(traces) { traces.map { it.samples(channel) } }
    val lo = remember(lines) { lines.mapNotNull { row -> row.minOfOrNull { it.value } }.minOrNull() }
    val hi = remember(lines) { lines.mapNotNull { row -> row.maxOfOrNull { it.value } }.maxOrNull() }
    if (lo == null || hi == null) {
        Text("No samples in this interval.")
        return
    }
    val span = traces.maxOf { it.length }
    val cursor = span * fraction
    Text("${value(lo)} – ${value(hi)} ${channel.unit}", style = MaterialTheme.typography.titleLarge)
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.height(202.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
            for (tick in 0..4) {
                val v = hi - (hi - lo) * tick / 4
                Text(if (hi == lo && tick != 2) "" else "%.2f".format(Locale.US, v).trimEnd('0').trimEnd('.'),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Canvas(Modifier.weight(1f).height(202.dp).padding(vertical = 8.dp)
            .pointerInput(Unit) { detectTapGestures { move((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { event, _ ->
                move((event.position.x / size.width).coerceIn(0f, 1f))
            } }
            .drawWithCache {
                // Cache geometry while the cursor moves across a long drive.
                val paths = traces.mapIndexed { i, trace ->
                    val path = Path()
                    val dots = mutableListOf<Offset>()
                    var previous = Float.NEGATIVE_INFINITY
                    for (point in lines[i]) {
                        val px = size.width * (point.seconds - trace.range.start) / span
                        val py = size.height * (if (hi == lo) .5f else ((hi - point.value) / (hi - lo)).toFloat())
                        if (channel.quality == "inferred" || channel.quality == "estimated" || point.seconds - previous > 10f) {
                            path.moveTo(px, py)
                            dots.add(Offset(px, py))
                        } else path.lineTo(px, py)
                        previous = point.seconds
                    }
                    path to dots
                }
                onDrawBehind {
                    for (step in 0..4) {
                        val y = size.height * step / 4
                        drawLine(colors.outlineVariant, Offset(0f, y), Offset(size.width, y))
                    }
                    traces.forEachIndexed { i, trace ->
                        for (marker in trace.data.events) if (marker.seconds in trace.range) {
                            val px = size.width * (marker.seconds - trace.range.start) / span
                            drawLine(amber.copy(alpha = .6f), Offset(px, 0f), Offset(px, size.height), 1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx())))
                        }
                        val (path, dots) = paths[i]
                        dots.forEach { drawCircle(trace.color, 2.dp.toPx(), it) }
                        drawPath(path, trace.color, style = Stroke(1.6.dp.toPx()))
                    }
                }
            }) {
            val px = size.width * fraction
            drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), 1.dp.toPx())
        }
    }
    val origin = if (compare) 0f else traces.first().range.start
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${seconds(origin)} s")
        Text("${seconds(origin + cursor)} s", color = colors.primary)
        Text("${seconds(origin + span)} s")
    }
    traces.forEachIndexed { i, trace ->
        val time = cursor + trace.range.start
        val points = lines[i]
        val p = if (time <= trace.range.endInclusive) points.nearest(time) else null
        val label = if (!compare) "" else if (i == 0) "A · " else "B · "
        val reading = if (p == null) "—" else "${value(p.value)} ${channel.unit} at ${seconds(p.seconds)} s"
        Text("$label$reading · ${points.size} samples", color = trace.color)
        trace.data.events.lastOrNull { it.seconds in trace.range && it.seconds <= time + .001f && time <= trace.range.endInclusive + .001f }?.let {
            Text("${label}Last event · ${it.label} · ${seconds(it.seconds)} s", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!compare) {
        val markers = remember(traces) { traces.first().data.events.filter { it.seconds in traces.first().range } }
        if (markers.isNotEmpty()) {
            val last = markers.lastOrNull { it.seconds < origin + cursor - .01f }
            val next = markers.firstOrNull { it.seconds > origin + cursor + .01f }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = last != null, onClick = { last?.let { move((it.seconds - origin) / span) } }) {
                    Text("Previous event")
                }
                TextButton(enabled = next != null, onClick = { next?.let { move((it.seconds - origin) / span) } }) {
                    Text("Next event")
                }
            }
        }
    }
    Text(if (compare) "Aligned at interval start · drag to inspect" else "Tap or drag to inspect the nearest reading",
        Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
}

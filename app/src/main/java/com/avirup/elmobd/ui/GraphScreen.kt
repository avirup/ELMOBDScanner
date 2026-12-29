package com.avirup.elmobd.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.dashboard.DashStyle
import com.avirup.elmobd.dashboard.Face
import com.avirup.elmobd.dashboard.FaceInk
import com.avirup.elmobd.dashboard.GaugeScale
import com.avirup.elmobd.dashboard.InstrumentFace
import com.avirup.elmobd.dashboard.Seen
import com.avirup.elmobd.dashboard.Tile
import com.avirup.elmobd.dashboard.Trace
import com.avirup.elmobd.dashboard.generalScale
import com.avirup.elmobd.dashboard.line
import com.avirup.elmobd.dashboard.lineRange
import com.avirup.elmobd.dashboard.liveTrace
import com.avirup.elmobd.dashboard.tileState
import com.avirup.elmobd.dashboard.write
import com.avirup.elmobd.engine.HistoryPoint
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.engine.Reading
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.engine.Wanted
import com.avirup.elmobd.engine.gaugeLimits
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.DurationUnit

// Round ends around everything visible, and the distance between the lines.
internal fun graphScale(values: List<Double>, general: GaugeScale): Pair<GaugeScale, Double> {
    val range = lineRange(values, general)
    val step = GaugeScale(range.start, range.endInclusive).step(5)
    return GaugeScale(floor(range.start / step) * step, ceil(range.endInclusive / step) * step) to step
}

// The usual time between the latest readings. A pause does not count. Null when there are too few.
internal fun reached(points: List<HistoryPoint>): Duration? =
    points.takeLast(21).zipWithNext().filter { (_, next) -> next.joined }.map { (last, next) -> next.at - last.at }
        .sorted().let { if (it.size < 3) null else it[it.size / 2] }

// Integrate only the line segments actually drawn. Pauses contribute no time.
internal fun coveredAverage(points: List<HistoryPoint>): Double? {
    var seconds = 0.0
    var area = 0.0
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        if (!b.joined || b.at <= a.at) continue
        val dt = (b.at - a.at).toDouble(DurationUnit.SECONDS)
        seconds += dt
        area += (a.value + b.value) * .5 * dt
    }
    return if (seconds > 0) area / seconds else null
}

internal fun nearestPoint(trace: Trace, span: Duration, fraction: Float): HistoryPoint? {
    val at = trace.now - span * (1.0 - fraction.coerceIn(0f, 1f))
    return trace.points.minByOrNull { (it.at - at).absoluteValue }
}

private enum class ViewMode { Trend, Gauge, Inspect }

// The last minutes of one number. "key" names its actual ECU, as in Capability.key.
@Composable
internal fun GraphScreen(scanner: ScannerRepository, key: ValueKey, files: List<VehicleFile>, back: () -> Unit, record: () -> Unit) {
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val readings by scanner.readings.collectAsStateWithLifecycle()
    // Stays after the connection is lost, like the line itself.
    var last by remember(key) { mutableStateOf(scanner.capabilities.value.find { it.key == key }) }
    LaunchedEffect(capabilities, key) { capabilities.find { it.key == key }?.let { last = it } }
    var minutes by rememberSaveable { mutableStateOf(1) }
    Ask(scanner, remember(key) { Wanted(large = key) })
    KeepScreenOn()

    var mode by rememberSaveable(key) { mutableStateOf(ViewMode.Trend) }
    val live by liveTrace(scanner.history, key, minutes.minutes)
    val car by scanner.currentCar.collectAsStateWithLifecycle()
    // Hold the time axis still while inspecting. Acquisition continues in the background.
    var frozen by remember(key, minutes, car) { mutableStateOf<Trace?>(null) }
    var cursor by remember(key, minutes, car) { mutableStateOf(1f) }
    LaunchedEffect(mode, minutes, car, live.points.isNotEmpty()) {
        if (mode == ViewMode.Inspect && frozen == null && live.points.isNotEmpty()) frozen = live
    }
    val trace = if (mode == ViewMode.Inspect) frozen ?: live else live
    val point = if (mode == ViewMode.Inspect) nearestPoint(trace, minutes.minutes, cursor) else null
    fun inspect(fraction: Float) {
        if (frozen == null && live.points.isNotEmpty()) frozen = live
        cursor = fraction
        mode = ViewMode.Inspect
    }
    val capability = last
    Page(capability?.measurement?.name ?: "Graph", back, header = { LiveStatus(scanner, files) },
        action = { LiveRecord(scanner, record) }) {
        if (capability == null) {
            item { Note("Not connected.", Modifier.padding(top = 24.dp)) }
            return@Page
        }
        val measurement = capability.measurement
        val reading = readings[key]
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (option in ViewMode.entries) FilterChip(mode == option, {
                    if (option == ViewMode.Inspect) inspect(1f) else {
                        mode = option
                        frozen = null
                    }
                }, { Text(option.name) })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Note(if (mode == ViewMode.Inspect) "Inspect reading" else "Current reading", Modifier.weight(1f))
                for (span in listOf(1, 5)) FilterChip(minutes == span, {
                    if (minutes != span) {
                        minutes = span
                        frozen = null
                        cursor = 1f
                    }
                }, { Text("$span min") })
            }
            when (mode) {
                ViewMode.Trend -> CurrentValue(measurement, reading)
                ViewMode.Gauge -> LiveDial(scanner, measurement, reading)
                ViewMode.Inspect -> if (point != null) {
                    Text(words(measurement, point.value), style = MaterialTheme.typography.headlineLarge)
                    Note("%.1f s before end of window".format((trace.now - point.at).toDouble(DurationUnit.SECONDS)))
                } else Note("No readings yet")
            }
            Graph(measurement, trace, minutes, point, mode == ViewMode.Gauge, ::inspect)
            if (mode == ViewMode.Inspect) Note("Drag to inspect a sample. Tap Trend to return to live data.")
        }
        item {
            val values = trace.points.map { it.value }
            if (values.isNotEmpty()) {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        for ((label, value) in listOf("Minimum" to values.min(), "Average" to coveredAverage(trace.points),
                            "Maximum" to values.max())) {
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Note(label)
                                Text(value?.let { numberText(MeasuredValue.Number(it), measurement) } ?: "—",
                                    textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    }
                }
            }
            reached(trace.points)?.let { InfoRow("Read every", "%.1f s".format(it.toDouble(DurationUnit.SECONDS))) }
            InfoRow("ECU", capability.ecu)
            InfoRow("Source", "${if (capability.request.isStandard) "Standard reading" else "Vehicle file"} ${capability.request.wire}")
            if (!capability.confirmed) Note("Not checked against a known value", Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun CurrentValue(measurement: Measurement, reading: Reading?) {
    val shown = readingText(measurement, reading?.sample, reading?.stale ?: false, reading?.pace ?: Pace.Normal)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(shown.text, color = if (shown.old || !shown.isValue) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            style = if (shown.isValue) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium)
        shown.unit?.let { Note(it, Modifier.padding(start = 6.dp, bottom = 4.dp)) }
    }
    if (shown.old) Note("Old value")
    shown.note?.let { Note(it) }
}

@Composable
private fun LiveDial(scanner: ScannerRepository, measurement: Measurement, reading: Reading?) {
    val tuning by scanner.tuning.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val tile = remember(measurement) { Tile(measurement.id, Face.Dial, 0, 0, 1, 1) }
    val state = tileState(tile, measurement, reading?.let { Seen(it.sample, it.stale, it.pace) },
        gaugeLimits(measurement.id, tuning, selected?.file))
    InstrumentFace(state, DashStyle.Digital, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().height(224.dp))
    if (state.old) Note("Old value")
}

private fun words(measurement: Measurement, value: Double) =
    "${numberText(MeasuredValue.Number(value), measurement)} ${measurement.unit.orEmpty()}"

@Composable
private fun Graph(measurement: Measurement, trace: Trace, minutes: Int, point: HistoryPoint?,
                  compact: Boolean, inspect: (Float) -> Unit) {
    val context = LocalContext.current
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = remember(color) {
        FaceInk(color, sport = false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = context.resources.getFont(R.font.barlow_medium)
            textAlign = Paint.Align.CENTER
        })
    }
    val general = remember(measurement) { generalScale(measurement.id, measurement).let { GaugeScale(it.start, it.endInclusive) } }
    val spoken = if (trace.points.isEmpty()) "Graph, no readings yet" else "Graph of the last $minutes minutes"
    val latestInspect by rememberUpdatedState(inspect)
    val density = LocalDensity.current
    val leftPx = with(density) { 52.dp.toPx() }
    val rightPx = with(density) { 4.dp.toPx() }
    fun select(x: Float, width: Int) = latestInspect(((x - leftPx) / (width - leftPx - rightPx).coerceAtLeast(1f)).coerceIn(0f, 1f))
    Canvas(Modifier.fillMaxWidth().height(if (compact) 132.dp else 254.dp).semantics { contentDescription = spoken }
        .pointerInput(minutes, density) { detectTapGestures { select(it.x, size.width) } }
        .pointerInput(minutes, density) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                select(change.position.x, size.width)
            }
        }) {
        val left = leftPx
        val height = 14.sp.toPx()
        val area = Rect(left, height, size.width - rightPx, size.height - height * 2)
        val (scale, step) = graphScale(trace.points.map { it.value }, general)
        for (mark in scale.marks(step)) {
            val y = area.bottom - area.height * scale.position(mark)
            drawLine(grid, Offset(area.left, y), Offset(area.right, y), 1.dp.toPx())
            write(ink, scale.text(mark, step), left * .44f, y, height, text, left * .84f)
        }
        val wide = 90.dp.toPx()
        write(ink, "$minutes min ago", area.left + wide / 2, size.height - height * .7f, height, text, wide)
        write(ink, if (point == null) "Now" else "End", area.right - wide / 4, size.height - height * .7f, height, text, wide)
        line(trace.points, trace.now, minutes.minutes, scale.low, scale.high, area, color, 2.dp.toPx())
        if (point != null) {
            val x = area.right - area.width * ((trace.now - point.at) / minutes.minutes).toFloat().coerceIn(0f, 1f)
            val y = area.bottom - area.height * scale.position(point.value)
            drawLine(text, Offset(x, area.top), Offset(x, area.bottom), 1.dp.toPx())
            drawCircle(color, 5.dp.toPx(), Offset(x, y))
        }
        if (trace.points.isEmpty()) write(ink, "No readings yet", area.center.x, area.center.y, height * 1.1f, text, area.width)
    }
}

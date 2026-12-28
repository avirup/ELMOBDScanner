package com.avirup.elmobd.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.dashboard.FaceInk
import com.avirup.elmobd.dashboard.GaugeScale
import com.avirup.elmobd.dashboard.Trace
import com.avirup.elmobd.dashboard.generalScale
import com.avirup.elmobd.dashboard.line
import com.avirup.elmobd.dashboard.lineRange
import com.avirup.elmobd.dashboard.liveTrace
import com.avirup.elmobd.dashboard.write
import com.avirup.elmobd.engine.HistoryPoint
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.engine.Wanted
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

// The last minutes of one number. "key" names its actual ECU, as in Capability.key.
@Composable
internal fun GraphScreen(scanner: ScannerRepository, key: ValueKey, back: () -> Unit) {
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val readings by scanner.readings.collectAsStateWithLifecycle()
    // Stays after the connection is lost, like the line itself.
    var last by remember(key) { mutableStateOf(scanner.capabilities.value.find { it.key == key }) }
    LaunchedEffect(capabilities, key) { capabilities.find { it.key == key }?.let { last = it } }
    var minutes by rememberSaveable { mutableStateOf(1) }
    Ask(scanner, remember(key) { Wanted(large = key) })
    KeepScreenOn()

    val trace by liveTrace(scanner.history, key, minutes.minutes)
    val capability = last
    Page(capability?.measurement?.name ?: "Graph", back) {
        if (capability == null) {
            item { Note("Not connected.", Modifier.padding(top = 24.dp)) }
            return@Page
        }
        val measurement = capability.measurement
        val reading = readings[key]
        item {
            val shown = readingText(measurement, reading?.sample, reading?.stale ?: false, reading?.pace ?: Pace.Normal)
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.Bottom) {
                Text(shown.text, color = if (shown.old || !shown.isValue) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    style = if (shown.isValue) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium)
                shown.unit?.let { Note(it, Modifier.padding(start = 6.dp, bottom = 4.dp)) }
            }
            if (shown.old) Note("Old value")
            shown.note?.let { Note(it) }
        }
        item {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (span in listOf(1, 5)) FilterChip(minutes == span, { minutes = span }, { Text("$span min") })
            }
            Graph(measurement, trace, minutes)
        }
        item {
            val values = trace.points.map { it.value }
            if (values.isNotEmpty()) {
                InfoRow("Lowest", words(measurement, values.min()))
                InfoRow("Highest", words(measurement, values.max()))
            }
            reached(trace.points)?.let { InfoRow("Read every", "%.1f s".format(it.toDouble(DurationUnit.SECONDS))) }
            InfoRow("ECU", capability.ecu)
            InfoRow("Source", "${if (capability.request.isStandard) "Standard reading" else "Vehicle file"} ${capability.request.wire}")
            if (!capability.confirmed) Note("Not checked against a known value", Modifier.padding(top = 8.dp))
        }
    }
}

private fun words(measurement: Measurement, value: Double) =
    "${numberText(MeasuredValue.Number(value), measurement)} ${measurement.unit.orEmpty()}"

@Composable
private fun Graph(measurement: Measurement, trace: Trace, minutes: Int) {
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
    Canvas(Modifier.fillMaxWidth().height(280.dp).semantics { contentDescription = spoken }) {
        val left = 52.dp.toPx()
        val height = 14.sp.toPx()
        val area = Rect(left, height, size.width - 4.dp.toPx(), size.height - height * 2)
        val (scale, step) = graphScale(trace.points.map { it.value }, general)
        for (mark in scale.marks(step)) {
            val y = area.bottom - area.height * scale.position(mark)
            drawLine(grid, Offset(area.left, y), Offset(area.right, y), 1.dp.toPx())
            write(ink, scale.text(mark, step), left * .44f, y, height, text, left * .84f)
        }
        val wide = 90.dp.toPx()
        write(ink, "$minutes min ago", area.left + wide / 2, size.height - height * .7f, height, text, wide)
        write(ink, "Now", area.right - wide / 4, size.height - height * .7f, height, text, wide)
        line(trace.points, trace.now, minutes.minutes, scale.low, scale.high, area, color, 2.dp.toPx())
        if (trace.points.isEmpty()) write(ink, "No readings yet", area.center.x, area.center.y, height * 1.1f, text, area.width)
    }
}

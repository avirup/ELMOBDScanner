package com.avirup.elmobd.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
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
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.engine.Wanted
import com.avirup.elmobd.ui.design.Layout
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

// The last minutes of one number. "key" names its actual ECU, as in Capability.key.
@Composable
internal fun GraphScreen(app: ScannerApp, key: ValueKey, back: () -> Unit, record: () -> Unit) {
    val scanner = app.scanner
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val readings by scanner.readings.collectAsStateWithLifecycle()
    // Stays after the connection is lost, like the line itself.
    var last by remember(key) { mutableStateOf(scanner.capabilities.value.find { it.key == key }) }
    LaunchedEffect(capabilities, key) { capabilities.find { it.key == key }?.let { last = it } }
    var minutes by rememberSaveable(key) { mutableStateOf(1) }
    Ask(scanner, remember(key) { Wanted(large = key) })
    KeepScreenOn()

    val trace by liveTrace(scanner.history, key, minutes.minutes)
    val capability = last
    Page(capability?.measurement?.name ?: "Measurement", back, header = { RecordingNotice(scanner) },
        action = { LiveAction(liveControl(app, phoneLink(app), record)) }) {
        if (capability == null) {
            item { Note("Not connected.", Modifier.padding(top = Layout.section)) }
            return@Page
        }
        val measurement = capability.measurement
        item {
            MeasurementTrend(measurement, liveValue(measurement, readings[key]), trace, minutes) { minutes = it }
        }
        item {
            CardTitle("About this reading")
            PlainCard {
                Column(Modifier.padding(horizontal = Layout.inset)) {
                    reached(trace.points)?.let { InfoRow("Read every", "${it.toDouble(DurationUnit.SECONDS).fixed(1)} s") }
                    InfoRow("ECU", capability.ecu)
                    val source = if (capability.request.isStandard) "Standard reading" else "Vehicle file"
                    InfoRow("Source", "$source ${capability.request.wire}")
                    if (!capability.confirmed) Note("Not checked against a known value", Modifier.padding(vertical = Layout.related))
                }
            }
        }
    }
}

internal fun trendStatistics(points: List<HistoryPoint>): List<Pair<String, Double?>> = listOf(
    "Minimum" to points.minOfOrNull { it.value },
    "Average" to coveredAverage(points),
    "Maximum" to points.maxOfOrNull { it.value }
)

private val windows = listOf(1, 5)

@Composable
internal fun MeasurementTrend(measurement: Measurement, shown: ReadingText, trace: Trace, minutes: Int,
                              select: (Int) -> Unit) = PlainCard {
    Column(Modifier.padding(horizontal = Layout.inset).padding(top = Layout.inset)) {
        val colors = MaterialTheme.colorScheme
        val style = if (shown.unit == null) MaterialTheme.typography.titleLarge
            else MaterialTheme.typography.headlineLarge.copy(fontSize = 48.sp, lineHeight = 54.sp)
        val ink = if (shown.old || !shown.isValue) colors.onSurfaceVariant else colors.onSurface
        val range: @Composable () -> Unit = {
            SegmentedControl(windows.map { "$it min" }, windows.indexOf(minutes)) { select(windows[it]) }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val width = rememberTextMeasurer().measure(metricLabel(shown.text, shown.unit), style.digits, softWrap = false).size.width
            if (width + with(density) { 198.sp.toPx() } > constraints.maxWidth) {
                Column(verticalArrangement = Arrangement.spacedBy(Layout.related)) {
                    MetricValue(shown.text, shown.unit, style = style, color = ink)
                    range()
                }
            } else Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                MetricValue(shown.text, shown.unit, style = style, color = ink)
                range()
            }
        }
        ReadingNotes(shown)
        TrendChart(measurement, trace, minutes)
        HorizontalDivider(Modifier.padding(top = Layout.gap))
        StatisticsRow(trendStatistics(trace.points).map { (name, value) ->
            name to (value?.let { numberText(MeasuredValue.Number(it), measurement, grouped = true) } ?: "—")
        })
    }
}

internal fun trendDescription(points: List<HistoryPoint>, minutes: Int): String {
    if (points.isEmpty()) return "Trend, no readings yet"
    val gaps = (1 until points.size).count { !points[it].joined }
    val span = if (minutes == 1) "1 minute" else "$minutes minutes"
    val count = if (points.size == 1) "1 reading" else "${whole(points.size)} readings"
    return "Trend over $span, $count" + when (gaps) {
        0 -> ""
        1 -> ", 1 gap"
        else -> ", ${whole(gaps)} gaps"
    }
}

@Composable
internal fun TrendChart(measurement: Measurement, trace: Trace, minutes: Int, from: String = "$minutes min ago", to: String = "Now") {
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
    val spoken = trendDescription(trace.points, minutes)
    Canvas(Modifier.fillMaxWidth().height(254.dp).semantics { contentDescription = spoken }) {
        val left = 52.dp.toPx()
        val rightPx = 4.dp.toPx()
        val height = 14.sp.toPx()
        val area = Rect(left, height, size.width - rightPx, size.height - height * 2)
        val (scale, step) = graphScale(trace.points.map { it.value }, general)
        for (mark in scale.marks(step)) {
            val y = area.bottom - area.height * scale.position(mark)
            drawLine(grid, Offset(area.left, y), Offset(area.right, y), 1.dp.toPx())
            write(ink, scale.text(mark, step), left * .44f, y, height, text, left * .84f)
        }
        val wide = 90.dp.toPx()
        write(ink, from, area.left + wide / 2, size.height - height * .7f, height, text, wide)
        write(ink, to, area.right - wide / 4, size.height - height * .7f, height, text, wide)
        line(trace.points, trace.now, minutes.minutes, scale.low, scale.high, area, color, 2.dp.toPx())
        if (trace.points.isEmpty()) write(ink, "No readings yet", area.center.x, area.center.y, height * 1.1f, text, area.width)
    }
}

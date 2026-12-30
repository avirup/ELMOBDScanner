package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.recording.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val searchFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
internal data class TripStamp(val month: String, val day: String, val fullDate: String, val range: String, val searchDate: String)

// The automatic stop countdown is part of the graph, but not the drive.
internal fun tripStamp(started: Long, duration: Long, zone: ZoneId = ZoneId.systemDefault(),
                       formats: PhoneFormats = phoneFormats): TripStamp {
    val ended = started + duration
    val start = Instant.ofEpochMilli(started).atZone(zone)
    val date = start.toLocalDate()
    val days = ChronoUnit.DAYS.between(date, Instant.ofEpochMilli(ended).atZone(zone).toLocalDate())
    val suffix = when (days) {
        0L -> ""
        1L -> " (+1 day)"
        else -> " (+$days days)"
    }
    return TripStamp(formats.month(started, zone), formats.date(date, year = false), formats.date(date),
        "${formats.time(started, zone)} - ${formats.time(ended, zone)}$suffix", searchFormat.format(start))
}

@Composable
internal fun TripTime(trip: Journey, modifier: Modifier = Modifier) =
    tripStamp(trip.started, trip.duration).run { TripTime(fullDate, range, modifier) }

@Composable
private fun TripTime(date: String, range: String, modifier: Modifier = Modifier) {
    val time = MaterialTheme.typography.bodyMedium.digits.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(buildAnnotatedString {
        append(date)
        append("  ")
        withStyle(time.toSpanStyle()) { append(range) }
    }, modifier, style = MaterialTheme.typography.titleMedium.digits)
}

// A name that does not fit beside the time moves to its own line instead of breaking inside a word.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripHeading(stamp: TripStamp, car: String) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TripTime(stamp.day, stamp.range, Modifier.padding(end = Layout.related))
        Text(car, style = MaterialTheme.typography.titleSmall)
    }

internal class TripPreview(val distance: Distance?, val points: List<PlotPoint>)

internal suspend fun TripHistory.preview(trip: Journey, signals: List<Signal>): TripPreview {
    val context = currentCoroutineContext()
    val line = Plot(0, trip.duration, DISTANCE_BREAK, buckets = 96)
    val distance = distance(trip, signals) {
        context.ensureActive()
        line.add(it)
    }
    return TripPreview(distance, line.points())
}

internal fun DrawScope.tripLine(points: List<PlotPoint>, start: Long, width: Long, low: Double, high: Double,
                                ink: Color, selected: PlotPoint? = null) {
    var last = Offset.Zero
    var segment = -1L
    val pad = 4.dp.toPx()
    fun position(p: PlotPoint) = Offset(
        pad + (size.width - 2 * pad) * (p.time - start) / width,
        if (low == high) center.y else pad + (size.height - 2 * pad) * ((high - p.value) / (high - low)).toFloat())
    for (point in points) {
        val here = position(point)
        if (segment == point.segment) drawLine(ink, last, here, 1.6.dp.toPx())
        else drawCircle(ink, 1.8.dp.toPx(), here)
        segment = point.segment
        last = here
    }
    selected?.let {
        val here = position(it)
        drawLine(ink.copy(alpha = .65f), Offset(here.x, 0f), Offset(here.x, size.height), 1.dp.toPx())
        drawCircle(Color.White, 4.dp.toPx(), here)
        drawCircle(ink, 2.5.dp.toPx(), here)
    }
}

@Composable
internal fun SpeedTrace(preview: TripPreview?, trip: Journey) {
    val ink = MaterialTheme.colorScheme.primary
    val points = preview?.points.orEmpty()
    if (points.isEmpty()) return
    val peak = points.maxOf { it.value }
    Canvas(Modifier.fillMaxWidth().padding(vertical = Layout.related).height(43.dp)
        .semantics { contentDescription = "Peak recorded speed ${peak.fixed(1)} km/h" }) {
        tripLine(points, 0, maxOf(1L, trip.duration), 0.0, peak, ink)
    }
}

@Composable
internal fun RowScope.TripMetric(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(value, style = MaterialTheme.typography.titleSmall.digits)
        Note(label)
    }
}

internal val Distance?.lengthText get() = this?.let { "${it.km.fixed(2)} km" } ?: "—"
internal val Distance?.speedText get() = this?.let { "${it.average.fixed(1)} km/h" } ?: "—"

@Composable
internal fun TripCard(trip: Journey, stamp: TripStamp, load: suspend () -> TripPreview, open: () -> Unit) {
    val result = historyValue(trip.id) { runCatching { load() } }
    val preview = result?.getOrNull()
    val distance = preview?.distance
    PlainCard(Modifier.padding(bottom = Layout.gap)) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(Layout.inset)) {
            TripHeading(stamp, trip.carLabel)
            when {
                result == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = Layout.inset))
                result.isFailure -> Note("Could not read speed data.")
                else -> SpeedTrace(preview, trip)
            }
            HorizontalDivider(Modifier.padding(vertical = Layout.related))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth < 260.dp * LocalDensity.current.fontScale) {
                    Column {
                        InfoRow("Distance", distance.lengthText)
                        InfoRow("Duration", elapsed(trip.duration))
                        InfoRow("Avg. speed", distance.speedText)
                    }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Layout.related)) {
                    TripMetric("Distance", distance.lengthText)
                    TripMetric("Duration", elapsed(trip.duration))
                    TripMetric("Avg. speed", distance.speedText)
                }
            }
        }
    }
}

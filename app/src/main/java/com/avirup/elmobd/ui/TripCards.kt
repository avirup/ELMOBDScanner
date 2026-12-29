package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.recording.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class TripStamp(val month: String, val day: String, val fullDate: String, val range: String)

// The automatic stop countdown is part of the graph, but not the drive.
internal fun tripStamp(started: Long, duration: Long, zone: ZoneId = ZoneId.systemDefault()): TripStamp {
    val start = Instant.ofEpochMilli(started).atZone(zone)
    val end = start.toInstant().plusMillis(duration).atZone(zone)
    val days = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate())
    val clock = DateTimeFormatter.ofPattern("HH:mm")
    val suffix = when (days) {
        0L -> ""
        1L -> " (+1 day)"
        else -> " (+$days days)"
    }
    return TripStamp(start.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
        start.format(DateTimeFormatter.ofPattern("d MMM")), start.format(DateTimeFormatter.ofPattern("d MMM yyyy")),
        "${start.format(clock)} - ${end.format(clock)}$suffix")
}

@Composable
internal fun TripTime(trip: Journey) = TripTime(tripStamp(trip.started, trip.duration), year = true)

@Composable
private fun TripTime(stamp: TripStamp, year: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(if (year) stamp.fullDate else stamp.day, style = MaterialTheme.typography.titleMedium.digits)
        Text(stamp.range, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium.digits)
    }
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
    Canvas(Modifier.fillMaxWidth().padding(vertical = 9.dp).height(43.dp)
        .semantics { contentDescription = "Vehicle speed over the trip" }) {
        tripLine(points, 0, maxOf(1L, trip.duration), 0.0, points.maxOf { it.value }, ink)
    }
}

@Composable
internal fun RowScope.TripMetric(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(value, style = MaterialTheme.typography.titleSmall.digits)
        Note(label)
    }
}

internal val Distance?.lengthText get() = this?.let { "%.2f km".format(it.km) } ?: "—"
internal val Distance?.speedText get() = this?.let { "%.1f km/h".format(it.average) } ?: "—"

@Composable
internal fun TripCard(trip: Journey, stamp: TripStamp, showCar: Boolean, load: suspend () -> TripPreview, open: () -> Unit) {
    val result = historyValue(trip.id) { runCatching { load() } }
    val preview = result?.getOrNull()
    val distance = preview?.distance
    PlainCard(Modifier.padding(bottom = 12.dp)) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(16.dp)) {
            TripTime(stamp, year = false)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (showCar) Note(trip.name, Modifier.weight(1f).padding(end = 8.dp))
                Note(trip.reason.label)
            }
            when {
                result == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 16.dp))
                result.isFailure -> Note("Could not read speed data.")
                else -> SpeedTrace(preview, trip)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TripMetric("Distance", distance.lengthText)
                TripMetric("Duration", elapsed(trip.duration))
                TripMetric("Avg. speed", distance.speedText)
            }
            if (trip.note.isNotBlank()) Note(trip.note.take(90), Modifier.padding(top = 8.dp))
        }
    }
}

package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.recording.*
import kotlin.math.abs

// Select a retained sample, never an interpolated value in an interruption.
internal fun tripSample(points: List<PlotPoint>, time: Long) = points.minByOrNull { abs(it.time - time) }

@Composable
internal fun TripChart(graphs: TripGraphs, trip: Journey, signal: Signal) {
    val total = maxOf(1L, trip.elapsed, trip.duration)
    var width by rememberSaveable { mutableLongStateOf(total) }
    var start by rememberSaveable { mutableLongStateOf(0) }
    var cursor by rememberSaveable { mutableLongStateOf(0) }
    val end = start + width
    val from = start
    val data = historyValue(trip.id, from, end, signal.key) {
        runCatching { graphs.points(signal, from, end) }
    }
    val points = data?.getOrNull().orEmpty()
    val point = remember(points, cursor) { tripSample(points, cursor) }
    val low = remember(points) { points.minOfOrNull { it.value } }
    val high = remember(points) { points.maxOfOrNull { it.value } }
    GlowCard(Modifier.padding(top = 12.dp)) {
        if (point == null || low == null || high == null) {
            Note(when {
                data == null -> "Loading graph…"
                data.isFailure -> "Could not load this graph."
                else -> "No readings in this interval."
            }, Modifier.padding(vertical = 20.dp))
        } else {
            val ink = MaterialTheme.colorScheme.primary
            val grid = MaterialTheme.colorScheme.outline
            val value = "%.2f %s".format(point.value, signal.unit)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { MetricValue("%.2f".format(point.value), signal.unit) }
                Text(elapsed(point.time), color = ink, style = MaterialTheme.typography.titleSmall.digits)
            }
            Row(Modifier.fillMaxWidth().height(208.dp)) {
                Column(Modifier.fillMaxHeight().padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End) {
                    if (high != low) for (i in 0..4) Note("%.2f".format(high - (high - low) * i / 4))
                    else Note("%.2f".format(high))
                }
                fun inspect(x: Float, pixels: Int, padding: Float) {
                    val fraction = ((x - padding) / (pixels - 2 * padding).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    cursor = from + (width * fraction.toDouble()).toLong()
                }
                Canvas(Modifier.weight(1f).fillMaxHeight().semantics {
                    contentDescription = "${signal.name}, $value at ${elapsed(point.time)}"
                }.pointerInput(from, end) {
                    detectTapGestures { inspect(it.x, size.width, 4.dp.toPx()) }
                }.pointerInput(from, end) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        inspect(change.position.x, size.width, 4.dp.toPx())
                    }
                }) {
                    for (i in 0..4) {
                        val y = 4.dp.toPx() + (size.height - 8.dp.toPx()) * i / 4
                        drawLine(grid.copy(alpha = .55f), Offset(0f, y), Offset(size.width, y))
                    }
                    tripLine(points, from, width, low, high, ink, point)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Note(elapsed(start))
                Note(elapsed(start + width / 2))
                Note(elapsed(end))
            }
            Note("Drag to inspect a recorded sample.", Modifier.padding(top = 10.dp))
        }
        fun zoom(next: Long) {
            val center = point?.time ?: (start + width / 2)
            start = (center - next / 2).coerceIn(0L, total - next)
            width = next
            cursor = center
        }
        fun pan(delta: Long) {
            start = (start + delta).coerceIn(0L, total - width)
            cursor = start + width / 2
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Action("Earlier", Modifier.weight(1.7f), secondary = true, enabled = start > 0) { pan(-width / 2) }
            Action("−", Modifier.weight(1f).semantics { contentDescription = "Zoom out" },
                secondary = true, enabled = width < total) { zoom(minOf(total, width * 2)) }
            Action("+", Modifier.weight(1f).semantics { contentDescription = "Zoom in" },
                secondary = true, enabled = width > 1000) { zoom(maxOf(1000L, width / 2)) }
            Action("Later", Modifier.weight(1.7f), secondary = true, enabled = end < total) { pan(width / 2) }
        }
    }
    if (low != null && high != null) PlainCard(Modifier.padding(top = 12.dp)) {
        StatisticsRow(listOf("Minimum" to "%.2f".format(low), "Maximum" to "%.2f".format(high),
            "Trip gaps" to trip.gaps.toString()))
    }
}

package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.recording.*
import kotlinx.coroutines.*

@Composable
internal fun TripChart(history: TripHistory, trip: Journey, signal: Signal) {
    val total = maxOf(1L, trip.elapsed, trip.duration)
    var width by rememberSaveable { mutableLongStateOf(total) }
    var start by rememberSaveable { mutableLongStateOf(0) }
    val end = start + width
    var longest by remember { mutableStateOf<Long?>(null) }
    val data by produceState<Result<List<PlotPoint>>?>(null, start, end, signal.key) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val limit = longest ?: history.longest(trip, signal).also { longest = it }
                val plot = Plot(start, end, limit)
                history.rows(trip, signal) {
                    ensureActive()
                    plot.add(it)
                }
                plot.points()
            }
        }
    }
    val points = data?.getOrNull().orEmpty()
    val ink = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    if (points.isEmpty()) {
        Note(when {
            data == null -> "Loading graph…"
            data?.isFailure == true -> "Could not load this graph."
            else -> "No readings in this interval."
        }, Modifier.padding(vertical = 20.dp))
    } else {
        val low = points.minOf { it.value }
        val high = points.maxOf { it.value }
        val range = "%.2f to %.2f %s".format(low, high, signal.unit)
        Note(range, Modifier.padding(vertical = 8.dp))
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = "${signal.name}, $range" }) {
            for (i in 0..4) {
                val y = size.height * i / 4
                drawLine(grid, Offset(0f, y), Offset(size.width, y))
            }
            var last = Offset.Zero
            var segment = -1L
            for (point in points) {
                val x = size.width * (point.time - start) / width
                val y = if (low == high) size.height / 2 else size.height * ((high - point.value) / (high - low)).toFloat()
                val here = Offset(x, y)
                if (segment == point.segment) drawLine(ink, last, here, 1.5.dp.toPx())
                else drawCircle(ink, 2.dp.toPx(), here)
                segment = point.segment
                last = here
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Note(elapsed(start))
        Note(elapsed(end))
    }
    fun zoom(next: Long) {
        start = (start + (width - next) / 2).coerceIn(0L, total - next)
        width = next
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton({ start = maxOf(0, start - width / 2) }, enabled = start > 0) { Text("Earlier") }
        TextButton({ zoom(minOf(total, width * 2)) }, enabled = width < total) { Text("−") }
        TextButton({ zoom(maxOf(1000L, width / 2)) }, enabled = width > 1000) { Text("+") }
        TextButton({ start = minOf(total - width, start + width / 2) }, enabled = end < total) { Text("Later") }
    }
}

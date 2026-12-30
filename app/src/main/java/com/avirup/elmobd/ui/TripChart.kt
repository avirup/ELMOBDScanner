package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.Layout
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.recording.*
import kotlin.math.abs

// Select a retained sample, never an interpolated value in an interruption.
internal fun tripSampleIndex(points: List<PlotPoint>, time: Long) =
    points.indices.minByOrNull { abs(points[it].time - time) }

internal fun splitChartControls(width: Dp, scale: Float) =
    width < Layout.target * 2 + Layout.fine * 3 + 168.dp * scale.coerceAtLeast(1f)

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
    var inspected by rememberSaveable(from, end, signal.key) { mutableIntStateOf(-1) }
    val index = remember(points, cursor, inspected) {
        inspected.takeIf { it in points.indices } ?: tripSampleIndex(points, cursor)
    }
    val point = index?.let { points[it] }
    val low = remember(points) { points.minOfOrNull { it.value } }
    val high = remember(points) { points.maxOfOrNull { it.value } }
    GlowCard(Modifier.padding(top = Layout.gap)) {
        if (index == null || point == null || low == null || high == null) {
            Note(when {
                data == null -> "Loading graph…"
                data.isFailure -> "Could not load this graph."
                else -> "No readings in this interval."
            }, Modifier.padding(vertical = Layout.section))
        } else {
            val ink = MaterialTheme.colorScheme.primary
            val grid = MaterialTheme.colorScheme.outline
            val value = point.value.fixed(2)
            val scale = LocalDensity.current.fontScale
            val compact = scale > 1.3f
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { MetricValue(value, signal.unit) }
                Text(elapsed(point.time), color = ink, style = MaterialTheme.typography.titleSmall.digits)
            }
            Row(Modifier.fillMaxWidth().height(208.dp)) {
                Column(Modifier.fillMaxHeight().widthIn(max = 104.dp).padding(end = Layout.related), verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End) {
                    if (high != low) for (i in 0..4 step (if (compact) 4 else 1)) Note((high - (high - low) * i / 4).fixed(2))
                    else Note(high.fixed(2))
                }
                fun inspect(x: Float, pixels: Int, padding: Float) {
                    val fraction = ((x - padding) / (pixels - 2 * padding).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    inspected = -1
                    cursor = from + (width * fraction.toDouble()).toLong()
                }
                Canvas(Modifier.weight(1f).fillMaxHeight().semantics {
                    val gap = index > 0 && points[index - 1].segment != point.segment
                    contentDescription = "${signal.name}, $value ${signal.unit} at ${elapsed(point.time)}" +
                        if (gap) ", after a gap" else ""
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction("Previous recorded sample") {
                            inspected = index - 1
                            true
                        })
                        if (index < points.lastIndex) add(CustomAccessibilityAction("Next recorded sample") {
                            inspected = index + 1
                            true
                        })
                    }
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
                Note(elapsed(start), Modifier.weight(1f, fill = false))
                if (scale <= 1f) Note(elapsed(start + width / 2))
                Note(elapsed(end), Modifier.weight(1f, fill = false))
            }
            Note("Drag to inspect a recorded sample.", Modifier.padding(top = Layout.gap))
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
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = Layout.gap)) {
            val split = splitChartControls(maxWidth, LocalDensity.current.fontScale)
            val spacing = Arrangement.spacedBy(Layout.fine)
            val earlier: @Composable RowScope.() -> Unit = {
                Action("Earlier", Modifier.weight(1f), secondary = true, enabled = start > 0) { pan(-width / 2) }
            }
            val later: @Composable RowScope.() -> Unit = {
                Action("Later", Modifier.weight(1f), secondary = true, enabled = end < total) { pan(width / 2) }
            }
            val zoomButtons: @Composable RowScope.() -> Unit = {
                val size = if (split) Modifier.weight(1f) else Modifier.width(Layout.target)
                Action("−", size.semantics { contentDescription = "Zoom out" },
                    secondary = true, enabled = width < total) { zoom(minOf(total, width * 2)) }
                Action("+", size.semantics { contentDescription = "Zoom in" },
                    secondary = true, enabled = width > 1000) { zoom(maxOf(1000L, width / 2)) }
            }
            if (split) Column(verticalArrangement = spacing) {
                Row(Modifier.fillMaxWidth(), spacing) { earlier(); later() }
                Row(Modifier.fillMaxWidth(), spacing) { zoomButtons() }
            } else Row(Modifier.fillMaxWidth(), spacing) { earlier(); zoomButtons(); later() }
        }
    }
    if (low != null && high != null) PlainCard(Modifier.padding(top = Layout.gap)) {
        StatisticsRow(listOf("Minimum" to low.fixed(2), "Maximum" to high.fixed(2),
            "Trip gaps" to whole(trip.gaps)))
    }
}

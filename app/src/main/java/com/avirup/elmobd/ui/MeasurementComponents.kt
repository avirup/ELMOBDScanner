package com.avirup.elmobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.engine.Reading
import com.avirup.elmobd.ui.design.Layout

internal fun liveValue(measurement: Measurement, reading: Reading?) =
    readingText(measurement, reading?.sample, reading?.stale ?: false, reading?.pace ?: Pace.Normal, grouped = true)

internal fun metricLabel(value: String, unit: String?, suffix: SpanStyle = SpanStyle()): AnnotatedString =
    buildAnnotatedString {
        append(value)
        if (!unit.isNullOrBlank()) withStyle(suffix) { append("\u00a0$unit") }
    }

@Composable
internal fun MetricValue(value: String, unit: String?, modifier: Modifier = Modifier,
                         style: TextStyle = MaterialTheme.typography.headlineMedium,
                         color: Color = MaterialTheme.colorScheme.onSurface) {
    val suffix = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(metricLabel(value, unit, suffix.toSpanStyle()), modifier, color, style = style.digits, textAlign = TextAlign.End)
}

@Composable
internal fun MeasurementRow(name: String, shown: ReadingText, numeric: Boolean, confirmed: Boolean,
                            modifier: Modifier, open: () -> Unit, trend: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = if (shown.old || !shown.isValue) colors.onSurfaceVariant else colors.onSurface
    val touch = if (numeric) Modifier.clickable(role = Role.Button, onClickLabel = "Show trend", onClick = open) else Modifier
    // The reference rows were 124 high. Let wrapped labels and warnings expand the shorter minimum.
    Column(modifier.then(touch).heightIn(min = if (numeric) Layout.measurement else Layout.action)
        .padding(end = Layout.inset, top = Layout.related, bottom = Layout.related),
        verticalArrangement = Arrangement.Center) {
        val title: @Composable () -> Unit = { Text(name, style = MaterialTheme.typography.bodyLarge) }
        val style = if (shown.unit == null) MaterialTheme.typography.titleSmall else MaterialTheme.typography.headlineMedium
        val measure = rememberTextMeasurer()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = measure.measure(metricLabel(shown.text, shown.unit), style.digits, softWrap = false).size.width
            val stack = width + with(LocalDensity.current) { 106.sp.toPx() } > constraints.maxWidth
            if (stack) Column(Modifier.fillMaxWidth()) {
                title()
                MetricValue(shown.text, shown.unit, Modifier.fillMaxWidth(), style, color)
                if (numeric) trend()
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = Layout.related)) {
                    title()
                    if (numeric) trend()
                }
                MetricValue(shown.text, shown.unit, style = style, color = color)
            }
        }
        if (!confirmed) Note("Not checked against a known value")
        ReadingNotes(shown)
    }
}

@Composable
internal fun ReadingNotes(shown: ReadingText) {
    if (shown.old) Note("Old value")
    shown.note?.let { Note(it) }
}

@Composable
internal fun SegmentedControl(options: List<String>, selected: Int, equalWidths: Boolean = false, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleSmall
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = options.maxOfOrNull { measure.measure(it, style, softWrap = false).size.width } ?: 0
    BoxWithConstraints {
        val cellWidth = with(density) { maxOf(Layout.target, widest.toDp() + Layout.related * 2) }
        val scroll = cellWidth * options.size + Layout.fine * 2 > maxWidth
        val row = if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier
        Row(Modifier.selectableGroup().background(if (equalWidths) colors.surface else colors.background,
            MaterialTheme.shapes.medium).then(row).padding(Layout.fine)) {
            options.forEachIndexed { index, label ->
                val on = selected == index
                val cell = when {
                    !equalWidths -> Modifier
                    scroll -> Modifier.width(cellWidth)
                    else -> Modifier.weight(1f)
                }
                Box(cell.background(if (on) colors.primaryContainer else Color.Transparent, MaterialTheme.shapes.small)
                    .selectable(on, role = Role.RadioButton) { select(index) }
                    .sizeIn(minWidth = Layout.target, minHeight = Layout.target).padding(horizontal = Layout.related),
                    contentAlignment = Alignment.Center) {
                    Text(label, textAlign = TextAlign.Center, color = if (on) colors.onPrimaryContainer else colors.onSurface, style = style)
                }
            }
        }
    }
}

@Composable
internal fun StatisticsRow(entries: List<Pair<String, String>>) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = Layout.inset)) {
        val stacked = maxWidth < 258.dp * LocalDensity.current.fontScale
        @Composable fun cell(entry: Pair<String, String>, modifier: Modifier) {
            Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(entry.second, style = MaterialTheme.typography.titleLarge.digits, textAlign = TextAlign.Center)
                Note(entry.first, align = TextAlign.Center)
            }
        }
        if (stacked) Column(verticalArrangement = Arrangement.spacedBy(Layout.related)) {
            entries.forEach { cell(it, Modifier.fillMaxWidth()) }
        } else Row(Modifier.fillMaxWidth()) {
            entries.forEach { cell(it, Modifier.weight(1f)) }
        }
    }
}

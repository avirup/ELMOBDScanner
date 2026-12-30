package com.avirup.elmobd.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.recording.PlotPoint
import com.avirup.elmobd.ui.design.AppPreset
import com.avirup.elmobd.ui.design.Layout

@Composable
internal fun ThemePicker(selected: AppPreset, back: () -> Unit, choose: (AppPreset) -> Unit) {
    CardPage("App theme", back) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = Layout.related),
            verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
            Note("Tap a theme to apply it immediately.")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
                for (preset in AppPreset.entries) ThemeOption(preset, preset == selected) { choose(preset) }
            }
            Row(Modifier.padding(top = Layout.related), verticalAlignment = Alignment.CenterVertically) {
                Picture(R.drawable.ic_info, null, 20, MaterialTheme.colorScheme.onSurfaceVariant)
                Note("Dashboard keeps its own theme.", Modifier.padding(start = Layout.gap))
            }
        }
    }
}

@Composable
private fun ThemeOption(preset: AppPreset, selected: Boolean, choose: () -> Unit) {
    val colors = preset.colors
    Surface(selected = selected, onClick = choose, modifier = Modifier.fillMaxWidth().semantics { role = Role.RadioButton },
        shape = MaterialTheme.shapes.large, border = if (selected) BorderStroke(2.dp, colors.primary) else null,
        color = if (selected) colors.primaryContainer else colors.surface, contentColor = colors.onSurface) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(Layout.inset)) {
            val stacked = maxWidth < 256.dp * LocalDensity.current.fontScale
            Column(verticalArrangement = Arrangement.spacedBy(Layout.related)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Layout.gap),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!stacked) ThemeSample(preset, Modifier.width(102.dp))
                    Column(Modifier.weight(1f)) {
                        Text(preset.name, style = MaterialTheme.typography.titleLarge)
                        Text(preset.description, color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = colors.primary))
                }
                if (stacked) ThemeSample(preset, Modifier.fillMaxWidth())
            }
        }
    }
}

// An illustrative trace, independent of the car and its connection.
private val previewTrace = listOf(49, 50, 49, 54, 52, 53, 51, 52, 50, 51, 56, 55, 51, 50, 52)
    .mapIndexed { index, value -> PlotPoint(index.toLong(), value.toDouble(), 0) }

@Composable
private fun ThemeSample(preset: AppPreset, modifier: Modifier) {
    Surface(modifier.clearAndSetSemantics { }, shape = MaterialTheme.shapes.medium, color = preset.colors.background) {
        Column(Modifier.padding(Layout.related)) {
            MetricValue("52", "kPa", style = MaterialTheme.typography.titleLarge)
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                tripLine(previewTrace, 0, previewTrace.last().time, 48.0, 57.0, preset.colors.primary)
            }
        }
    }
}

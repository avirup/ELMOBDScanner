package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import com.avirup.elmobd.ui.design.Layout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R

// Keep dates and units legible on narrow screens and with larger system text.
@Composable
internal fun VisitPair(content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 310.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(Layout.gap)) { content(Modifier.fillMaxWidth()) }
        } else {
            FieldRow { content(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun VisitOptions(title: String, summary: String, expanded: Boolean, toggle: () -> Unit,
                          content: @Composable ColumnScope.() -> Unit) = PlainCard {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand",
        onClick = toggle).semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }.padding(Layout.inset), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Layout.gap)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Note(summary)
        }
        Box(Modifier.rotate(if (expanded) 180f else 0f)) {
            Picture(R.drawable.ic_chevron_down, null, 20, MaterialTheme.colorScheme.primary)
        }
    }
    if (expanded) {
        CardDivider()
        Column(Modifier.padding(Layout.inset), verticalArrangement = Arrangement.spacedBy(Layout.related), content = content)
    }
}

@Composable
internal fun VisitReading(date: String, km: String, error: String?, onDate: (String) -> Unit, onKm: (String) -> Unit) {
    VisitPair { slot ->
        DateField("Date", date, slot, onDate)
        Field("Odometer", km, slot, "km", error = error, keyboard = KeyboardType.Number, longest = 7, change = onKm)
    }
}

@Composable
internal fun VisitSwitch(label: String, on: Boolean, detail: String?, modifier: Modifier = Modifier,
                         tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change)
        .heightIn(min = Layout.action).then(modifier), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Layout.gap)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            detail?.let { Text(it, color = tint, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(on, onCheckedChange = null)
    }
}

@Composable
internal fun VisitHint(icon: Int, title: String, detail: String) = GlowCard {
    Picture(icon, null, 32, MaterialTheme.colorScheme.primary)
    Text(title, Modifier.padding(top = Layout.related), style = MaterialTheme.typography.titleLarge)
    Note(detail, Modifier.padding(top = Layout.fine))
}

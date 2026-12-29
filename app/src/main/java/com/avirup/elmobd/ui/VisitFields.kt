package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R

// Keep dates and units legible on narrow screens and with larger system text.
@Composable
internal fun VisitPair(content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 310.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content(Modifier.fillMaxWidth()) }
        } else {
            FieldRow { content(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun VisitOptions(title: String, summary: String, expanded: Boolean, toggle: () -> Unit,
                          content: @Composable ColumnScope.() -> Unit) = PlainCard {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand",
        onClick = toggle).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Note(summary)
        }
        Box(Modifier.rotate(if (expanded) 180f else 0f)) {
            Picture(R.drawable.ic_chevron_down, null, 20, MaterialTheme.colorScheme.primary)
        }
    }
    if (expanded) {
        CardDivider()
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

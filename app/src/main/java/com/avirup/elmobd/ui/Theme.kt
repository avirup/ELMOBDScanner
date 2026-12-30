package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.ui.design.Layout

internal val buttonShape @Composable get() = MaterialTheme.shapes.medium

@Composable
internal fun Action(label: String, modifier: Modifier = Modifier, secondary: Boolean = false, icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val padding = PaddingValues(horizontal = Layout.gap, vertical = Layout.related)
    val size = modifier.heightIn(min = Layout.target)
    val labelContent: @Composable () -> Unit = {
        icon?.let { Picture(it, null, 20, LocalContentColor.current) }
        Text(label, if (icon == null) Modifier else Modifier.padding(start = Layout.related), textAlign = TextAlign.Center)
    }
    if (secondary) OutlinedButton(onClick, size, enabled, shape = buttonShape, contentPadding = padding) {
        labelContent()
    } else Button(onClick, size, enabled, shape = buttonShape, contentPadding = padding) {
        labelContent()
    }
}

@Composable
internal fun Section(text: String) =
    Text(text, Modifier.padding(top = 22.dp, bottom = 8.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun InfoRow(label: String, value: String) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1.25f), textAlign = TextAlign.End, style = MaterialTheme.typography.titleSmall)
    }
    HorizontalDivider()
}

// A line that opens something.
@Composable
internal fun LinkRow(label: String, note: String? = null, onClick: () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (note != null) Note(note)
        }
        Picture(R.drawable.ic_chevron_right, null, 19, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
internal fun Picture(icon: Int, description: String?, size: Int = 24, tint: Color = MaterialTheme.colorScheme.onSurface) =
    Icon(painterResource(icon), description, Modifier.size(size.dp), tint)

// Every screen but Home: a title with a way back, and a list below it.
@Composable
internal fun Page(title: String, back: () -> Unit, list: LazyListState = rememberLazyListState(),
                  header: @Composable () -> Unit = {}, action: @Composable () -> Unit = {},
                  footer: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) =
    CardPage(title, back, action = action, footer = footer) {
        header()
        LazyColumn(Modifier.fillMaxWidth().weight(1f), list, PaddingValues(bottom = Layout.section), content = content)
    }

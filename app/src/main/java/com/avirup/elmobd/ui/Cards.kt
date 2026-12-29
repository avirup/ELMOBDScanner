package com.avirup.elmobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R

// Digits of one width, so that numbers below each other line up.
internal val TextStyle.digits get() = copy(fontFeatureSettings = "tnum")

@Composable
internal fun PageTitle(title: String, back: () -> Unit, sub: String? = null, action: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // The button is wider than its place, so that the title stands near the arrow.
        Box(Modifier.width(34.dp)) {
            IconButton(back, Modifier.requiredSize(48.dp).offset(x = (-10).dp)) { Picture(R.drawable.ic_arrow_left, "Back") }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            sub?.let { Note(it) }
        }
        action()
    }

// Like Page, but with cards, and the body decides how it scrolls.
@Composable
internal fun CardPage(title: String, back: () -> Unit, sub: String? = null, action: @Composable () -> Unit = {},
                      footer: @Composable () -> Unit = {}, body: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        PageTitle(title, back, sub, action)
        body()
        footer()
    }

@Composable
internal fun FooterAction(label: String, icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) =
    Action(label, Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 54.dp), icon = icon, enabled = enabled, onClick = onClick)

// "save" is null until the input is complete. "remove" is only there for something saved, and asks first.
@Composable
internal fun FormPage(title: String, sub: String?, back: () -> Unit, label: String, save: (() -> Unit)?, remove: (() -> Unit)? = null,
                      body: @Composable ColumnScope.() -> Unit) {
    var removing by rememberSaveable { mutableStateOf(false) }
    CardPage(title, back, sub, action = {
        if (remove != null) IconButton({ removing = true }) { Picture(R.drawable.ic_trash, "Remove", tint = MaterialTheme.colorScheme.error) }
    }, footer = { FooterAction(label, enabled = save != null) { save?.invoke() } }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp), content = body)
    }
    if (removing && remove != null) AlertDialog(onDismissRequest = { removing = false }, title = { Text("Remove this entry?") },
        confirmButton = { TextButton({ removing = false; remove() }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ removing = false }) { Text("Cancel") } })
}

@Composable
internal fun CardTitle(text: String, right: String? = null, above: Dp = 20.dp) =
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = above, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        right?.let { Note(it) }
    }

@Composable
internal fun PlainCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) { Column(content = content) }

// The most important card of a page.
@Composable
internal fun GlowCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(Brush.radialGradient(listOf(Color(0xFF24403F), MaterialTheme.colorScheme.surface), radius = 700f),
        MaterialTheme.shapes.large).padding(18.dp), content = content)

// One row of a long list that looks like a single card.
@Composable
internal fun ListCard(index: Int, size: Int, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val top = if (index == 0) 16.dp else 0.dp
    val bottom = if (index == size - 1) 16.dp else 0.dp
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(top, top, bottom, bottom), color = MaterialTheme.colorScheme.surface) {
        Column {
            if (index > 0) CardDivider()
            Row(Modifier.clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), content = content)
                Picture(R.drawable.ic_chevron_right, null, 18, MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun CardDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp))

@Composable
internal fun CardLink(label: String, note: String?, icon: Int, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(start = 16.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Picture(icon, null, 22, MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            note?.let { Note(it) }
        }
        Picture(R.drawable.ic_chevron_right, null, 18, MaterialTheme.colorScheme.onSurfaceVariant)
    }

// One of several, where exactly one is chosen.
@Composable
internal fun CardChoice(label: String, note: String?, chosen: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(chosen, onClick = null)
        Column(Modifier.padding(start = 14.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            note?.let { Note(it) }
        }
    }

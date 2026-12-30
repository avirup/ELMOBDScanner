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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.ui.design.Layout

// Digits of one width, so that numbers below each other line up.
internal val TextStyle.digits get() = copy(fontFeatureSettings = "tnum")

@Composable
internal fun PageTitle(title: String, back: (() -> Unit)?, sub: String? = null, action: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().heightIn(min = Layout.header).padding(vertical = Layout.fine), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(back, Modifier.size(Layout.target)) { Picture(R.drawable.ic_arrow_left, "Back") }
        // Keep Back and recording reachable when a long title wraps at large font scales.
        Column(Modifier.weight(1f).heightIn(max = Layout.header + Layout.target)
            .verticalScroll(rememberScrollState())) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            sub?.let { Note(it) }
        }
        action()
    }

// Like Page, but with cards, and the body decides how it scrolls. No back button when "back" is null.
@Composable
internal fun CardPage(title: String, back: (() -> Unit)?, sub: String? = null, action: @Composable () -> Unit = {},
                      footer: @Composable () -> Unit = {}, body: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Layout.inset)) {
        PageTitle(title, back, sub, action)
        body()
        footer()
    }

// A CardPage whose cards scroll together. "Page" is the one for long lists.
@Composable
internal fun ScrollPage(title: String, back: (() -> Unit)?, sub: String? = null, action: @Composable () -> Unit = {},
                        footer: @Composable () -> Unit = {}, spacing: Dp = 0.dp, body: @Composable ColumnScope.() -> Unit) =
    CardPage(title, back, sub, action, footer) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.section),
            verticalArrangement = Arrangement.spacedBy(spacing), content = body)
    }

@Composable
internal fun FooterAction(label: String, icon: Int? = null, enabled: Boolean = true, secondary: Boolean = false, onClick: () -> Unit) =
    Action(label, Modifier.fillMaxWidth().padding(vertical = Layout.gap).heightIn(min = Layout.footer), secondary, icon, enabled, onClick)

// "save" is null until the input is complete. "remove" is only there for something saved, and asks first.
@Composable
internal fun FormPage(title: String, sub: String?, back: () -> Unit, label: String, save: (() -> Unit)?, remove: (() -> Unit)? = null,
                      removalLabel: String = "entry", body: @Composable ColumnScope.() -> Unit) {
    var removing by rememberSaveable { mutableStateOf(false) }
    CardPage(title, back, sub, action = {
        if (remove != null) IconButton({ removing = true }) { Picture(R.drawable.ic_trash, "Remove", tint = MaterialTheme.colorScheme.error) }
    }, footer = { FooterAction(label, enabled = save != null) { save?.invoke() } }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Layout.gap), content = body)
    }
    if (removing && remove != null) AlertDialog(onDismissRequest = { removing = false }, title = { Text("Remove this $removalLabel?") },
        text = { Text("This permanently removes the $removalLabel from $sub.") },
        confirmButton = { TextButton({ removing = false; remove() }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ removing = false }) { Text("Cancel") } })
}

@Composable
internal fun CardTitle(text: String, right: String? = null, above: Dp = Layout.heading) =
    Row(Modifier.fillMaxWidth().padding(start = Layout.fine, end = Layout.fine, top = above, bottom = Layout.related), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        right?.let { Note(it) }
    }

@Composable
internal fun PlainCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) { Column(content = content) }

// The most important card of a page.
@Composable
internal fun GlowCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    PlainCard(modifier) { Column(Modifier.padding(Layout.inset), content = content) }

// Keep internal edges square, even when a preset changes the card radius.
internal fun groupShape(base: CornerBasedShape, index: Int, size: Int): CornerBasedShape {
    val square = CornerSize(0.dp)
    return base.copy(
        topStart = if (index == 0) base.topStart else square,
        topEnd = if (index == 0) base.topEnd else square,
        bottomStart = if (index == size - 1) base.bottomStart else square,
        bottomEnd = if (index == size - 1) base.bottomEnd else square
    )
}

// The child owns the interaction, including drag handles and checkboxes.
@Composable
internal fun GroupedItem(index: Int, size: Int, modifier: Modifier = Modifier, lifted: Boolean = false,
                         content: @Composable ColumnScope.() -> Unit) {
    val base = MaterialTheme.shapes.large
    val shape = if (lifted) base else groupShape(base, index, size)
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().clip(shape).background(if (lifted) colors.surfaceContainerHigh else colors.surface)) {
        if (index > 0) CardDivider()
        content()
    }
}

@Composable
internal fun ListCard(index: Int, size: Int, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    GroupedItem(index, size) { CardRow(onClick = onClick, content = content) }

@Composable
internal fun CardDivider() = HorizontalDivider(Modifier.padding(horizontal = Layout.inset))

// A few fixed rows in one card. A long list uses ListCard.
@Composable
internal fun <T> CardList(items: List<T>, row: @Composable (T) -> Unit) = PlainCard {
    items.forEachIndexed { index, item ->
        if (index > 0) CardDivider()
        row(item)
    }
}

@Composable
internal fun CardRow(icon: Int? = null, onClick: (() -> Unit)? = null, right: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val action = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = Layout.action)
        .padding(start = Layout.inset, end = Layout.gap, top = Layout.related, bottom = Layout.related),
        horizontalArrangement = Arrangement.spacedBy(Layout.related), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Picture(it, null, 22, MaterialTheme.colorScheme.primary) }
        Column(Modifier.weight(1f), content = content)
        right?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall.digits) }
        if (onClick != null) Picture(R.drawable.ic_chevron_right, null, 18, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun CardLink(label: String, note: String?, icon: Int, onClick: () -> Unit) =
    CardRow(icon, onClick) { RowLabel(label, note) }

// Something to read, with a short result at the end.
@Composable
internal fun CardFact(label: String, notes: List<String> = emptyList(), right: String? = null) = CardRow(right = right) {
    RowLabel(label, null)
    for (note in notes) Note(note)
}

@Composable
internal fun RowLabel(label: String, note: String?) {
    Text(label, style = MaterialTheme.typography.bodyMedium)
    note?.let { Note(it) }
}

// One of several, where exactly one is chosen.
@Composable
internal fun CardChoice(label: String, note: String?, chosen: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = Layout.action).padding(horizontal = Layout.inset, vertical = Layout.related),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(chosen, onClick = null)
        Column(Modifier.weight(1f).padding(start = Layout.gap)) { RowLabel(label, note) }
    }

// How much of something is used or reached. The number always stands beside it.
@Composable
internal fun Bar(share: Float, color: Color) =
    Box(Modifier.fillMaxWidth().height(7.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.outlineVariant)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(7.dp).clip(MaterialTheme.shapes.small).background(color))
    }

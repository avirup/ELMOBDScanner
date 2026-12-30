package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.Layout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// Two fields beside each other. A message below one of them does not move the other.
@Composable
internal fun FieldRow(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Layout.gap), content = content)

@Composable
private fun FieldBox(label: String, modifier: Modifier = Modifier, edge: Color = MaterialTheme.colorScheme.outline, strong: Boolean = false,
                     icon: Int? = null, content: @Composable () -> Unit) = MaterialTheme.shapes.medium.let { shape ->
    Row(modifier.fillMaxWidth().heightIn(min = Layout.field).background(MaterialTheme.colorScheme.surfaceContainerLow, shape)
        .border(if (strong) 2.dp else 1.dp, edge, shape).padding(horizontal = Layout.inset, vertical = Layout.related), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            content()
        }
        icon?.let { Picture(it, null, 20, MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// Allow backspace even for a prefilled value longer than the current limit.
internal fun acceptsEdit(previous: String, next: String, limit: Int) =
    next.length <= limit || next.length < previous.length

@Composable
internal fun Field(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null, hint: String? = null, error: String? = null,
                   keyboard: KeyboardType = KeyboardType.Text, lines: Int = 1, longest: Int = 100,
                   imeAction: ImeAction = if (lines > 1) ImeAction.Default else ImeAction.Next, icon: Int? = null,
                   change: (String) -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val edge = if (error != null) MaterialTheme.colorScheme.error else if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Column(modifier) {
        BasicTextField(value, { if (acceptsEdit(value, it, longest)) change(it) }, Modifier.fillMaxWidth().semantics { if (error != null) error(error) },
            textStyle = MaterialTheme.typography.bodyMedium.digits.copy(color = MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, keyboardType = keyboard,
                imeAction = imeAction),
            singleLine = lines == 1, minLines = lines, interactionSource = touch, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)) { input ->
            FieldBox(label, edge = edge, strong = focused || error != null, icon = icon) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { input() }
                    unit?.let { Note(it, Modifier.padding(start = Layout.related)) }
                }
            }
        }
        if (error != null) Row(Modifier.padding(start = 2.dp, top = Layout.fine), Arrangement.spacedBy(Layout.related), Alignment.CenterVertically) {
            Picture(R.drawable.ic_warning, null, 15, MaterialTheme.colorScheme.error)
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
        } else hint?.let {
            Text(it, Modifier.padding(start = 2.dp, top = Layout.fine), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
    }
}

private val LocalDate.utcMillis get() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

// Only today and earlier. "value" is an ISO date.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateField(label: String, value: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    FieldBox(label, modifier.clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "Choose a date", role = Role.Button) { open = true },
        icon = R.drawable.ic_calendar) { Text(dateText(value), style = MaterialTheme.typography.bodyMedium.digits) }
    if (!open) return
    val state = rememberDatePickerState(LocalDate.parse(value).utcMillis, selectableDates = remember {
        val today = LocalDate.now()
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.utcMillis
            override fun isSelectableYear(year: Int) = year <= today.year
        }
    })
    DatePickerDialog(onDismissRequest = { open = false }, confirmButton = {
        TextButton({
            state.selectedDateMillis?.let { change(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
            open = false
        }, enabled = state.selectedDateMillis != null) { Text("Use this date") }
    }, dismissButton = { TextButton({ open = false }) { Text("Cancel") } }) { DatePicker(state) }
}

@Composable
internal fun <T> ChoiceField(label: String, value: String, options: List<Pair<T, String>>, modifier: Modifier = Modifier, choose: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        FieldBox(label, Modifier.clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "Choose", role = Role.DropdownList) { open = true },
            icon = R.drawable.ic_chevron_down) { Text(value, style = MaterialTheme.typography.bodyMedium.digits) }
        DropdownMenu(open, { open = false }) {
            for ((option, name) in options) DropdownMenuItem({ Text(name, style = MaterialTheme.typography.bodyMedium) }, {
                open = false
                choose(option)
            })
        }
    }
}

@Composable
internal fun Tick(label: String, on: Boolean, modifier: Modifier = Modifier, note: String? = null, compact: Boolean = false, change: (Boolean) -> Unit) =
    Row(modifier.toggleable(on, role = Role.Checkbox, onValueChange = change).heightIn(min = Layout.target), Arrangement.spacedBy(if (compact) Layout.related else Layout.gap), Alignment.CenterVertically) {
        Checkbox(on, onCheckedChange = null)
        Column {
            Text(label, style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
            note?.let { Note(it) }
        }
    }

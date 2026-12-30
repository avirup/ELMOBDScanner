package com.avirup.elmobd.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.design.connectedInk
import com.avirup.elmobd.ui.design.recordInk

// The usual height of the card in every state, so that the tiles below it stay in place. Long text makes it taller.
internal val homeCardHeight = 220.dp

// The connection and the trip. While one is recorded, the card shows only what the trip needs.
@Composable
internal fun HomeCard(trip: TripState, panel: Panel, phone: PhoneState, adapter: String?,
                      car: CarState?, discoveryComplete: Boolean, hasCar: Boolean,
                      run: (PanelAction) -> Unit, record: () -> Unit, stop: () -> Unit, confirm: () -> Unit) {
    val answering = car is CarState.Answering
    val edge = when {
        trip.active -> MaterialTheme.colorScheme.error
        answering -> MaterialTheme.colorScheme.primary
        else -> null
    }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
        border = edge?.let { BorderStroke(1.dp, it.copy(alpha = 0.4f)) }) {
        Column(Modifier.heightIn(min = homeCardHeight).padding(Layout.inset), verticalArrangement = Arrangement.SpaceBetween) {
            when {
                trip.active -> Recording(trip, panel, answering, run, stop)
                answering -> Connected(trip, adapter, discoveryComplete, discoveryComplete && !hasCar, run, record, confirm)
                else -> NotConnected(panel, phone, adapter, car != null, recordingHint(trip, false, false), run)
            }
        }
    }
}

@Composable
private fun NotConnected(panel: Panel, phone: PhoneState, adapter: String?, linked: Boolean, hint: String?, run: (PanelAction) -> Unit) {
    Column {
        Text(panel.title, style = MaterialTheme.typography.titleLarge)
        Note(panel.note)
        hint?.let { Note(it, Modifier.padding(top = 4.dp)) }
    }
    panel.action?.let { action ->
        Column(Modifier.fillMaxWidth().padding(vertical = Layout.gap), verticalArrangement = Arrangement.spacedBy(Layout.related)) {
            val full = Modifier.fillMaxWidth().heightIn(min = Layout.action)
            Action(action.label, full, secondary = action == PanelAction.Cancel || action == PanelAction.Disconnect,
                icon = if (action == PanelAction.OpenBluetooth) R.drawable.ic_bluetooth else null) { run(action) }
            panel.second?.let { Action(it.label, full, secondary = true) { run(it) } }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (phone == PhoneState.Off) Stage("Bluetooth", R.drawable.ic_bluetooth_off, "Off", MaterialTheme.colorScheme.tertiary)
        else Stage("Bluetooth", R.drawable.ic_bluetooth, phone.radioOn)
        Link(linked, Modifier.weight(1f))
        Stage(adapter ?: "Adapter", R.drawable.ic_cable, linked)
        Link(false, Modifier.weight(1f))
        Stage("ECU", R.drawable.ic_cpu, false)
    }
}

@Composable
private fun Connected(trip: TripState, adapter: String?, identified: Boolean, unknown: Boolean,
                      run: (PanelAction) -> Unit, record: () -> Unit, confirm: () -> Unit) {
    val hint = recordingHint(trip, true, identified)
    val large = LocalDensity.current.fontScale > 1.2f
    val disconnect: @Composable () -> Unit = {
        Action(PanelAction.Disconnect.label, secondary = true) { run(PanelAction.Disconnect) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(connectedInk)
        Column(Modifier.weight(1f).padding(horizontal = Layout.related)) {
            Text("ECU connected", color = connectedInk, style = MaterialTheme.typography.titleMedium)
            Note(if (adapter == null) "Unnamed adapter" else adapterNote(adapter))
        }
        if (!large) disconnect()
    }
    if (large) disconnect()
    if (unknown) Column(Modifier.padding(top = Layout.gap)) {
        Text("Which car is this?", style = MaterialTheme.typography.titleMedium)
        Note("Links trips to your car.")
        Action("Confirm", Modifier.fillMaxWidth().padding(top = Layout.related), secondary = true, onClick = confirm)
    }
    Button(record, Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = Layout.action), enabled = trip.ready, shape = buttonShape) {
        Picture(R.drawable.ic_record, null, 22, if (trip.ready) recordInk else LocalContentColor.current)
        Text("Record trip", Modifier.padding(start = 10.dp))
    }
    if (hint != null || !unknown) Note(hint ?: "Recording continues with the screen off.", Modifier.fillMaxWidth().padding(top = 8.dp), TextAlign.Center)
}

@Composable
private fun Recording(trip: TripState, panel: Panel, answering: Boolean, run: (PanelAction) -> Unit, stop: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(MaterialTheme.colorScheme.error)
        Text(trip.phase.label, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
        if (answering && LocalDensity.current.fontScale <= 1.2f) Text("ECU connected", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
    }
    Column(Modifier.padding(vertical = 6.dp)) {
        // Digits of one width, so that the time does not shake.
        Text(elapsed(trip.elapsed), style = MaterialTheme.typography.headlineLarge.copy(fontSize = (52 / LocalDensity.current.fontScale.coerceIn(1f, 2f)).sp, lineHeight = 57.sp, fontFeatureSettings = "tnum"))
        countdown(trip)?.let { Note(it) }
        if (!answering) Note("${panel.title}. ${panel.note}")
    }
    if (trip.phase != TripPhase.Saving) Column(verticalArrangement = Arrangement.spacedBy(Layout.related)) {
        val help = if (answering) null else panel.duringTrip
        Button(stop, Modifier.fillMaxWidth().heightIn(min = Layout.action), shape = buttonShape, colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
            Text("Stop recording")
        }
        help?.let { Action(it.label, Modifier.fillMaxWidth().heightIn(min = Layout.action), secondary = true) { run(it) } }
    }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.background(color.copy(alpha = 0.2f), CircleShape).padding(4.dp)) {
    Box(Modifier.size(10.dp).background(color, CircleShape))
}

private val PhoneState.radioOn get() = this == PhoneState.Ready || this == PhoneState.NothingChosen || this == PhoneState.NothingPaired

@Composable
private fun Link(ready: Boolean, modifier: Modifier) = HorizontalDivider(modifier.padding(bottom = 24.dp),
    color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)

@Composable
private fun Stage(name: String, icon: Int, ready: Boolean) = Stage(name, icon, if (ready) "Ready" else "Waiting",
    if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Stage(name: String, icon: Int, state: String, color: Color) =
    Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Picture(icon, state, tint = color)
        Text(name, Modifier.padding(top = 6.dp), color, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium)
    }

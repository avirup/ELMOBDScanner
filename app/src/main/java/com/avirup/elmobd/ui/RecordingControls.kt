package com.avirup.elmobd.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.design.Layout

// What the one button of a live page does now.
internal enum class LiveTask { Connect, Record, Stop }

internal class LiveControl(val task: LiveTask, val enabled: Boolean, val run: () -> Unit)

// A running trip can always be stopped, also after the connection was lost.
internal fun liveTask(trip: TripState, connection: ScannerState) = when {
    trip.active -> LiveTask.Stop
    connection is ScannerState.Connected -> LiveTask.Record
    else -> LiveTask.Connect
}

// Not while the app is already connecting or still closing.
internal fun canConnect(phone: PhoneState, connection: ScannerState) = phone == PhoneState.Ready &&
    (connection == ScannerState.Disconnected || connection is ScannerState.Failed)

@Composable
internal fun liveControl(app: ScannerApp, phone: PhoneLink, record: () -> Unit): LiveControl {
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val connection by app.scanner.connection.collectAsStateWithLifecycle()
    return when (val task = liveTask(trip, connection)) {
        LiveTask.Connect -> LiveControl(task, canConnect(phone.state, connection), phone.connect)
        LiveTask.Record -> LiveControl(task, trip.canToggle(), record)
        LiveTask.Stop -> LiveControl(task, trip.canToggle()) { app.scanner.trip.stop() }
    }
}

@Composable
internal fun LiveAction(control: LiveControl) {
    val colors = MaterialTheme.colorScheme
    val stop = control.task == LiveTask.Stop
    val container by animateColorAsState(if (stop) colors.errorContainer else colors.primaryContainer, label = "container")
    val ink by animateColorAsState(if (stop) colors.onErrorContainer else colors.onPrimaryContainer, label = "ink")
    Button(control.run, Modifier.sizeIn(minHeight = Layout.target), enabled = control.enabled,
        shape = buttonShape, contentPadding = PaddingValues(horizontal = Layout.gap, vertical = Layout.related),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = ink)) {
        Morph(control.task) { task ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (task) {
                    LiveTask.Connect -> Picture(R.drawable.ic_bluetooth, null, 20, LocalContentColor.current)
                    LiveTask.Record -> Picture(R.drawable.ic_record, null, 20, colors.error)
                    LiveTask.Stop -> Box(Modifier.size(14.dp).background(colors.onErrorContainer))
                }
                Text(task.name, Modifier.padding(start = Layout.related))
            }
        }
    }
}

// The button keeps its place while its words and width change.
@Composable
private fun Morph(task: LiveTask, content: @Composable (LiveTask) -> Unit) =
    AnimatedContent(task, contentAlignment = Alignment.Center, label = "task") { content(it) }

@Composable
internal fun RecordingNotice(scanner: ScannerRepository) {
    val state by scanner.trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val discovery by scanner.discovered.collectAsStateWithLifecycle()
    val message = countdown(state) ?: recordingHint(state, connection.car is CarState.Answering, discovery.identity.complete)
    message?.let { Note(it, Modifier.padding(vertical = Layout.related)) }
}

internal fun TripState.canToggle() = if (active) phase != TripPhase.Saving else ready

internal fun recordingHint(state: TripState, answering: Boolean, discovered: Boolean): String? = when {
    state.active -> null
    state.scanning -> "Wait for the diagnostic scan"
    state.exploring -> "The Playground is running"
    state.message != null -> state.message
    state.ready || !answering -> null
    !discovered -> "Discovering car…"
    state.opened -> "Waiting for standard readings"
    else -> "Opening recordings…"
}

internal fun countdown(state: TripState): String? = untilStop(state)?.let { "Automatic stop in ${elapsed(it)}" }

// The same for a narrow line, such as "4:59".
internal fun minutesLeft(state: TripState): String? = untilStop(state)?.let { "%d:%02d".format(it / 60_000, it / 1000 % 60) }

// Rounded up to whole seconds.
private fun untilStop(state: TripState): Long? = state.remaining
    ?.takeIf { state.active && state.phase != TripPhase.Saving }
    ?.let { it.coerceAtLeast(0L) + 999L }

// The same button for the low header of the dashboard, in the colour of its style. Touches around it count too, up to 48 dp.
@Composable
internal fun LiveSmallAction(control: LiveControl, accent: Color) {
    val colors = MaterialTheme.colorScheme
    val stop = control.task == LiveTask.Stop
    val container by animateColorAsState(if (stop) colors.errorContainer else accent.copy(alpha = 0.15f), label = "container")
    val ink by animateColorAsState(if (stop) colors.onErrorContainer else accent, label = "ink")
    Box(Modifier.alpha(if (control.enabled) 1f else 0.45f).clip(MaterialTheme.shapes.small).background(container)
        .clickable(control.enabled, role = Role.Button, onClick = control.run)
        .heightIn(min = 34.dp).padding(horizontal = Layout.related), Alignment.Center) {
        Morph(control.task) { Text(it.name, color = ink, maxLines = 1, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp)) }
    }
}

internal fun elapsed(ms: Long): String {
    val seconds = ms / 1000
    return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

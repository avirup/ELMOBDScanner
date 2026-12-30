package com.avirup.elmobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.design.Layout

@Composable
internal fun LiveRecord(scanner: ScannerRepository, record: () -> Unit) {
    val state by scanner.trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    if (state.active || connection.car is CarState.Answering) {
        RecordingAction(state) { if (state.active) scanner.trip.stop() else record() }
    }
}

@Composable
internal fun RecordingAction(state: TripState, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = state.active
    Button(onClick, Modifier.sizeIn(minHeight = Layout.target), enabled = state.canToggle(),
        shape = buttonShape, contentPadding = PaddingValues(horizontal = Layout.gap, vertical = Layout.related),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) colors.errorContainer else colors.primaryContainer,
            contentColor = if (active) colors.onErrorContainer else colors.onPrimaryContainer
        )) {
        if (active) Box(Modifier.size(14.dp).background(colors.onErrorContainer))
        else Picture(R.drawable.ic_record, null, 20, colors.error)
        Text(if (active) "Stop" else "Record", Modifier.padding(start = Layout.related))
    }
}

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

internal fun recordingStatus(state: TripState) = "${state.phase.label} · ${elapsed(state.elapsed)}"

internal fun countdown(state: TripState): String? = state.remaining
    ?.takeIf { state.active && state.phase != TripPhase.Saving }
    ?.let { "Automatic stop in ${elapsed(it.coerceAtLeast(0L) + 999L)}" }

@Composable
internal fun RecordButton(scanner: ScannerRepository, state: TripState, record: () -> Unit) {
    TextButton(
        onClick = { if (state.active) scanner.trip.stop() else record() },
        enabled = state.canToggle(),
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentPadding = PaddingValues(horizontal = 6.dp)
    ) {
        if (state.active) Text("Stop", color = MaterialTheme.colorScheme.error) else Text("Record")
    }
}

internal fun elapsed(ms: Long): String {
    val seconds = ms / 1000
    return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

// For a glance. The trip itself shows the seconds.
internal fun roughly(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes == 0L) "${ms / 1000} s" else if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

package com.avirup.elmobd.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripSummary
import com.avirup.elmobd.engine.TripState
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RecordingControls(scanner: ScannerRepository, record: () -> Unit, summary: Boolean = false) {
    val trip = scanner.trip
    val state by trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val discovery by scanner.discovered.collectAsStateWithLifecycle()
    val answering = connection.car is CarState.Answering
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val hint = recordingHint(state, answering, discovery.identity.complete)
    Column(Modifier.fillMaxWidth().padding(vertical = if (landscape) 0.dp else 10.dp)) {
        if (landscape && (state.active || answering)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (state.active) {
                        Text(recordingStatus(state))
                        countdown(state)?.let { Note(it) }
                    } else hint?.let { Note(it) }
                }
                RecordButton(scanner, state, record)
            }
        } else if (state.active) {
            Text(recordingStatus(state), style = MaterialTheme.typography.titleMedium)
            countdown(state)?.let { Note(it) }
            if (state.phase != TripPhase.Saving)
                Action("Stop recording", Modifier.fillMaxWidth()) { trip.stop() }
        } else {
            if (answering) Button(onClick = record, enabled = state.ready, modifier = Modifier.fillMaxWidth()) { Text("Record") }
            hint?.let { Note(it) }
        }
        if (!state.active && summary) state.last?.let { LastTrip(it) }
    }
}

internal fun recordingHint(state: TripState, answering: Boolean, discovered: Boolean): String? = when {
    state.active -> null
    state.scanning -> "Wait for the diagnostic scan"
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
        enabled = if (state.active) state.phase != TripPhase.Saving else state.ready,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentPadding = PaddingValues(horizontal = 6.dp)
    ) {
        if (state.active) Text("Stop", color = MaterialTheme.colorScheme.error) else Text("Record")
    }
}

@Composable
private fun LastTrip(trip: TripSummary) {
    var expanded by rememberSaveable(trip.started) { mutableStateOf(false) }
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(trip.started))
    LinkRow("Last trip · ${trip.name}", "$date · ${elapsed(trip.durationMs)} · ${trip.reason.label}") {
        expanded = !expanded
    }
    if (expanded) {
        Note("${if (trip.reason.complete) "Complete" else "Partial"} · ${trip.channels.values.sum()} samples · ${trip.gaps} gaps")
        for ((channel, count) in trip.channels) InfoRow(channel, count.toString())
    }
}

internal fun elapsed(ms: Long): String {
    val seconds = ms / 1000
    return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

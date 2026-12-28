package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripSummary
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RecordingControls(scanner: ScannerRepository, record: () -> Unit, summary: Boolean = false) {
    val trip = scanner.trip
    val state by trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val discovery by scanner.discovered.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        if (state.active) {
            Text("${state.phase.label} · ${elapsed(state.elapsed)}", style = MaterialTheme.typography.titleMedium)
            state.remaining?.takeIf { state.phase != TripPhase.Saving }?.let {
                Note("Automatic stop in ${elapsed(it.coerceAtLeast(0L) + 999L)}")
            }
            SameCarQuestion(scanner)
            if (state.phase != TripPhase.Saving)
                Action("Stop recording", Modifier.fillMaxWidth()) { trip.stop() }
        } else {
            if (connection.car is CarState.Answering) {
                Button(onClick = record, enabled = state.ready, modifier = Modifier.fillMaxWidth()) { Text("Record") }
                when {
                    state.ready -> {}
                    !discovery.identity.complete -> Note("Discovering car…")
                    state.opened -> Note("Waiting for standard readings")
                    // Otherwise the message below gives the reason.
                    state.message == null -> Note("Opening recordings…")
                }
            }
            state.message?.let { Note(it) }
            if (summary) state.last?.let { LastTrip(it) }
        }
    }
}

@Composable
private fun SameCarQuestion(scanner: ScannerRepository) {
    val state by scanner.trip.state.collectAsStateWithLifecycle()
    if (state.phase != TripPhase.Confirm) return
    Action("Same car, resume") { scanner.trip.confirm() }
    Action("Different car", secondary = true) { scanner.trip.stop(TripEnd.Changed) }
}

// The short form for the header of the dashboard.
@Composable
internal fun RecordButton(scanner: ScannerRepository, record: () -> Unit) {
    val state by scanner.trip.state.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(false) }
    val confirm = state.phase == TripPhase.Confirm
    if (state.active) Note(elapsed(state.elapsed), Modifier.semantics { contentDescription = "${state.phase.label} ${elapsed(state.elapsed)}" })
    if (confirm) TextButton({ asking = true }) { Text("Same car?") }
    else if (state.active) TextButton({ scanner.trip.stop() }, enabled = state.phase != TripPhase.Saving) {
        Text("Stop", color = MaterialTheme.colorScheme.error)
    } else TextButton(record, enabled = state.ready) { Text("Record") }
    if (asking && confirm) AlertDialog(onDismissRequest = { asking = false }, title = { Text("Is this still the same car?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SameCarQuestion(scanner) } },
        confirmButton = { TextButton({ asking = false }) { Text("Later") } })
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

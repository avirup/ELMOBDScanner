package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
            val label = when (state.phase) {
                TripPhase.Starting -> "Starting recording…"
                TripPhase.Waiting -> "Waiting for the car"
                TripPhase.Confirm -> "Confirm the car while parked"
                TripPhase.Saving -> "Saving trip…"
                else -> "Recording"
            }
            Text("$label · ${elapsed(state.elapsed)}", style = MaterialTheme.typography.titleMedium)
            state.remaining?.takeIf { state.phase != TripPhase.Saving }?.let {
                Note("Automatic stop in ${elapsed(it.coerceAtLeast(0L) + 999L)}")
            }
            if (state.phase == TripPhase.Confirm) {
                Action("Same car, resume") { trip.confirm() }
                Action("Different car", secondary = true) { trip.stop(TripEnd.Changed) }
            }
            if (state.phase != TripPhase.Saving)
                Action("Stop recording", Modifier.fillMaxWidth()) { trip.stop() }
        } else {
            if (connection.car is CarState.Answering) {
                Button(onClick = record, enabled = state.ready, modifier = Modifier.fillMaxWidth()) { Text("Record") }
                if (!state.ready) Note(if (!discovery.identity.complete) "Discovering car…" else "Waiting for standard readings")
            }
            state.message?.let { Note(it) }
            if (summary) state.last?.let { LastTrip(it) }
        }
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

private fun elapsed(ms: Long): String {
    val seconds = ms / 1000
    return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

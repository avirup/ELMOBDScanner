package com.avirup.elmobd.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.*
import kotlinx.coroutines.*

private data class Review(val signals: List<Signal>, val distance: Distance?, val interruptions: List<Pair<Long, Boolean>>)

@Composable
private fun review(history: TripHistory, trip: Journey): Result<Review>? {
    val result by produceState<Result<Review>?>(null, trip.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val signals = history.signals(trip)
                Review(signals, history.distance(trip, signals), history.interruptions(trip))
            }
        }
    }
    return result
}

@Composable
internal fun ReviewTrip(app: ScannerApp, trip: Journey, back: () -> Unit, compare: () -> Unit,
                        editable: Boolean, edit: (String?) -> Unit) {
    val result = review(app.history, trip)
    val graphs = remember(trip.id) { TripGraphs(app.history, trip) }
    val signals = result?.getOrNull()?.signals.orEmpty()
    var channelId by rememberSaveable(trip.id) { mutableLongStateOf(0) }
    val signal = signals.find { it.key == channelId } ?: signals.firstOrNull { it.numeric } ?: signals.firstOrNull()
    var choosing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var note by rememberSaveable(trip.id, trip.note) { mutableStateOf(trip.note) }
    var filter by rememberSaveable { mutableStateOf(false) }
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val csv = rememberLauncherForActivityResult(CreateDocument("text/csv")) {
        if (it != null) app.tripFiles.save(it, trip, channelId.takeIf { filter && channelId != 0L }, false)
    }
    val zip = rememberLauncherForActivityResult(CreateDocument("application/zip")) {
        if (it != null) app.tripFiles.save(it, trip, channelId.takeIf { filter && channelId != 0L }, true)
    }
    var showGaps by rememberSaveable { mutableStateOf(false) }
    val changes = result?.getOrNull()?.interruptions.orEmpty()
    Page("Trip review", back) {
        item {
            Section(trip.name)
            Note(trip.date)
            Summary(trip, result)
            LinkRow("Compare with another trip", onClick = compare)
        }
        if (changes.isNotEmpty()) {
            item {
                LinkRow(if (showGaps) "Hide interruptions" else "Show interruptions") { showGaps = !showGaps }
            }
            if (showGaps) items(changes.size) { i ->
                val (time, lost) = changes[i]
                InfoRow(if (lost) "Gap started" else "Resumed", elapsed(time))
            }
        }
        if (signal != null) {
            item {
                Section("Recorded readings")
                LinkRow(signal.label, "Channel ${signal.key} · Choose measurement") { choosing = true }
                if (signal.numeric) key(signal.key) { TripChart(graphs, trip, signal) }
                else Note("Codes and flags are available in the export.")
            }
            item {
                Section("Export")
                Note("Elapsed time and readings only. ZIP also includes a trip summary. Car details and notes stay here.")
                Row {
                    Checkbox(filter, { filter = it }, enabled = !busy)
                    Text("Only ${signal.label}", Modifier.padding(vertical = 12.dp))
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ channelId = signal.key; csv.launch("readings.csv") }, enabled = !busy) { Text("Save CSV") }
                    OutlinedButton({ channelId = signal.key; zip.launch("trip.zip") }, enabled = !busy) { Text("Save ZIP") }
                }
            }
        }
        item {
            Section("Manage trip")
            OutlinedTextField(note, { if (it.length <= 4000) note = it }, Modifier.fillMaxWidth(),
                label = { Text("Private note") }, minLines = 2, maxLines = 6)
            Button({ edit(note) }, enabled = editable && note != trip.note) { Text("Save note") }
            if (!editable) Note("Finish recording or saving before changing a trip.")
            TextButton({ deleting = true }, enabled = editable) {
                Text("Delete trip", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (choosing) Picker("Measurement", signals.map { "${it.label} · #${it.key}" }, { choosing = false }) {
        channelId = signals[it].key
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete this trip?") },
        text = { Text("${trip.name} · ${trip.date}\nAll readings and notes will be permanently deleted.") },
        confirmButton = { TextButton({ deleting = false; edit(null) }, enabled = editable) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
}

private fun metrics(trip: Journey, result: Result<Review>?): Map<String, String> {
    val distance = result?.getOrNull()?.distance
    val unknown = when {
        result == null -> "Loading…"
        result.isFailure -> "Read failed"
        else -> "—"
    }
    return linkedMapOf(
        "Duration" to elapsed(trip.duration),
        "Distance" to (distance?.let { "%.2f km".format(it.km) } ?: unknown),
        "Average speed" to (distance?.let { "%.1f km/h".format(it.average) } ?: unknown),
        "Speed coverage" to (distance?.let { "%.1f%%".format(100.0 * it.covered / trip.duration) } ?: unknown),
        "Saved values" to trip.samples.toString(), "Gaps" to trip.gaps.toString(),
        "End" to trip.reason.label
    )
}

@Composable
private fun Summary(trip: Journey, result: Result<Review>?) {
    metrics(trip, result).forEach { (name, value) -> InfoRow(name, value) }
    Note("Distance and average use covered intervals only. Breaks and gaps over 5 seconds are excluded.")
    if (result?.isSuccess == true && result.getOrNull()?.distance == null)
        Note("No continuous speed data from a single identifiable source.")
}

@Composable
internal fun CompareTrips(history: TripHistory, first: Journey, second: Journey, back: () -> Unit) {
    val a = metrics(first, review(history, first))
    val b = metrics(second, review(history, second))
    Page("Compare trips", back) {
        item {
            Section("A · ${first.name}")
            Note(first.date)
            Section("B · ${second.name}")
            Note(second.date)
            for ((label, value) in a) {
                Section(label)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text("A  $value", Modifier.weight(1f))
                    Text("B  ${b[label]}", Modifier.weight(1f))
                }
                HorizontalDivider()
            }
            Note("Distance and average speed depend on coverage. A dash means insufficient data.")
        }
    }
}

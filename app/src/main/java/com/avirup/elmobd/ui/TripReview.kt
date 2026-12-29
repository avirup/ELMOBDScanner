package com.avirup.elmobd.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.*
import com.avirup.elmobd.vehicles.VehicleFile

private data class Review(val signals: List<Signal>, val preview: TripPreview, val interruptions: List<Pair<Long, Boolean>>)

@Composable
private fun review(history: TripHistory, trip: Journey): Result<Review>? = historyValue(trip.id) {
    runCatching {
        val signals = history.signals(trip)
        Review(signals, history.preview(trip, signals), history.interruptions(trip))
    }
}

private enum class ReviewTab { Overview, Readings, Fuel }

@Composable
internal fun ReviewTrip(app: ScannerApp, files: List<VehicleFile>, trip: Journey, back: () -> Unit, compare: () -> Unit,
                        editable: Boolean, edit: (String?) -> Unit) {
    val result = review(app.history, trip)
    val data = result?.getOrNull()
    var tab by rememberSaveable(trip.id) { mutableStateOf(ReviewTab.Overview) }
    var editing by rememberSaveable(trip.id) { mutableStateOf(false) }
    var exporting by rememberSaveable(trip.id) { mutableStateOf(false) }
    var showGaps by rememberSaveable(trip.id) { mutableStateOf(false) }
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    var configuring by rememberSaveable(trip.id) { mutableStateOf(false) }
    val cars by app.scanner.cars.collectAsStateWithLifecycle()
    val car = trip.car?.let { cars?.get(it) }
    if (configuring && car != null) {
        val file = files.find { it.id == (car.file?.id ?: car.noticeShownFor) }
        val close = { configuring = false }
        BackHandler(onBack = close)
        FuelModelForm(GarageCar(car, carName(car, file, files), CarStatus.Away, file), close) { next ->
            if (app.scanner.updateGarage(car.id, car.garage, next)) close()
            else Toast.makeText(app, "The car changed. Please try again.", Toast.LENGTH_SHORT).show()
        }
        return
    }
    val graphs = remember(trip.id) { TripGraphs(app.history, trip) }
    var channel by rememberSaveable(trip.id) { mutableLongStateOf(0) }
    TripActions(app, trip, exporting, { exporting = false }, editing, { editing = false }, editable, edit)
    CardPage("Trip review", back, action = {
        if (tab != ReviewTab.Readings) IconButton({ exporting = true }, enabled = !busy && data != null) {
            Picture(R.drawable.ic_download, "Export trip")
        }
        TripMenu(trip, { editing = true }, editable) { edit(null) }
    }) {
        TripTime(trip)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Surface(Modifier.fillMaxWidth().padding(vertical = 12.dp), shape = buttonShape) {
            Row(Modifier.padding(4.dp)) {
                for (option in ReviewTab.entries) {
                    val active = option == tab
                    Surface(selected = active, onClick = { tab = option }, modifier = Modifier.weight(1f),
                        shape = buttonShape, color = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface) {
                        Text(option.name, Modifier.padding(vertical = 11.dp), textAlign = TextAlign.Center,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        if (data == null) {
            Note(if (result == null) "Loading trip…" else "Could not read trip data.")
            return@CardPage
        }
        key(tab) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                when (tab) {
                    ReviewTab.Overview -> {
                        item { Summary(trip, data, showGaps) { showGaps = !showGaps } }
                        if (showGaps) items(data.interruptions.size) { i ->
                            val (time, lost) = data.interruptions[i]
                            InfoRow(if (lost) "Gap started" else "Resumed", elapsed(time))
                        }
                        item {
                            Note("Distance and average speed exclude breaks and gaps over 5 seconds.", Modifier.padding(vertical = 12.dp))
                            if (data.preview.distance == null) Note("No continuous speed data from a single identifiable source.")
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Action("Compare", Modifier.weight(1f), secondary = true, onClick = compare)
                                Action(if (trip.note.isBlank()) "Add note" else "View note", Modifier.weight(1f),
                                    secondary = true) { editing = true }
                            }
                            if (trip.note.isNotBlank()) Note(trip.note, Modifier.padding(top = 12.dp))
                        }
                    }
                    ReviewTab.Readings -> item {
                        val signal = data.signals.find { it.key == channel }
                            ?: data.signals.firstOrNull { it.numeric } ?: data.signals.firstOrNull()
                        if (signal == null) {
                            Note("No readings were recorded for this trip.")
                            return@item
                        }
                        var choosing by remember { mutableStateOf(false) }
                        PlainCard {
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = true }.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Picture(R.drawable.ic_activity, null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(signal.name, style = MaterialTheme.typography.titleMedium)
                                    Note("${signal.ecu} · Channel ${signal.key}" + if (signal.confirmed) "" else " · Unconfirmed")
                                }
                                Text("Change", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (choosing) Picker("Measurement", data.signals.map { "${it.label} · #${it.key}" }, { choosing = false }) {
                            channel = data.signals[it].key
                        }
                        if (signal.numeric) key(signal.key) { TripChart(graphs, trip, signal) }
                        else Note("Codes and flags are available in the export.")
                        Action("Export trip", Modifier.fillMaxWidth().padding(top = 16.dp), secondary = true,
                            enabled = !busy) { exporting = true }
                    }
                    ReviewTab.Fuel -> item { FuelReview(app, trip, data.signals) { configuring = true } }
                }
            }
        }
    }
}

@Composable
private fun Summary(trip: Journey, data: Review, expanded: Boolean, toggle: () -> Unit) {
    val distance = data.preview.distance
    GlowCard {
        Note("Distance")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(distance.lengthText, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge.digits)
            Picture(R.drawable.ic_route, "Speed over the trip", tint = MaterialTheme.colorScheme.primary)
        }
        SpeedTrace(data.preview, trip)
        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        Row {
            TripMetric("Duration", elapsed(trip.duration))
            TripMetric("Average speed", distance.speedText)
        }
    }
    CardTitle("Recording", trip.reason.label)
    PlainCard {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TripMetric("Speed coverage", coverage(trip, distance))
            TripMetric("Values", "%,d".format(trip.samples))
            TripMetric(if (trip.gaps == 1L) "Gap" else "Gaps", trip.gaps.toString())
        }
        if (data.interruptions.isNotEmpty()) {
            CardDivider()
            TextButton(toggle, Modifier.fillMaxWidth()) {
                Picture(R.drawable.ic_warning, null, 18, MaterialTheme.colorScheme.tertiary)
                Text(if (expanded) "Hide interruptions" else "Show interruptions", Modifier.padding(start = 8.dp))
            }
        }
    }
}

private fun coverage(trip: Journey, distance: Distance?) =
    if (distance != null && trip.duration > 0) "%.1f%%".format(100.0 * distance.covered / trip.duration) else "—"

@Composable
internal fun CompareTrips(history: TripHistory, first: Journey, second: Journey, back: () -> Unit, choose: () -> Unit) {
    val a = review(history, first)
    val b = review(history, second)
    val left = a?.getOrNull()?.preview?.distance
    val right = b?.getOrNull()?.preview?.distance
    CardPage("Compare trips", back) {
        LazyColumn {
            item {
                PlainCard {
                    for ((letter, trip) in listOf("A" to first, "B" to second)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(letter, Modifier.padding(end = 14.dp), color = MaterialTheme.colorScheme.primary)
                            Column {
                                TripTime(trip)
                                if (first.car != second.car || first.name != second.name) Note(trip.name)
                            }
                        }
                        if (trip === first) CardDivider()
                    }
                }
                if (a == null || b == null) Note("Loading…")
                else if (a.isFailure || b.isFailure) Note("Could not read one of these trips.")
                Comparison("Measurement", "A", "B")
                Comparison("Distance", left.lengthText, right.lengthText)
                Comparison("Duration", elapsed(first.duration), elapsed(second.duration))
                Comparison("Avg. speed", left.speedText, right.speedText)
                Comparison("Coverage", coverage(first, left), coverage(second, right))
                Comparison("Saved values", first.samples.toString(), second.samples.toString())
                Comparison("Gaps", first.gaps.toString(), second.gaps.toString())
                Comparison("End", first.reason.label, second.reason.label)
                Note("Distance and average speed use covered intervals only. A dash means insufficient data.")
                FooterAction("Choose another trip", onClick = choose)
            }
        }
    }
}

@Composable
private fun Comparison(label: String, a: String, b: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Note(label, Modifier.weight(1.2f))
        for (value in listOf(a, b)) Text(value, Modifier.weight(1f), textAlign = TextAlign.End,
            style = MaterialTheme.typography.titleSmall.digits)
    }
    HorizontalDivider()
}

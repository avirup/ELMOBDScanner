package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.Layout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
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
                        editable: Boolean, openNote: () -> Unit, delete: () -> Unit) {
    val result = review(app.history, trip)
    val data = result?.getOrNull()
    var tab by rememberSaveable(trip.id) { mutableStateOf(ReviewTab.Overview) }
    var showGaps by rememberSaveable(trip.id) { mutableStateOf(false) }
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    var configuring by rememberSaveable(trip.id) { mutableStateOf(false) }
    val cars by app.scanner.cars.collectAsStateWithLifecycle()
    val car = trip.car?.let { cars?.get(it) }
    if (configuring && car != null) {
        val file = car.savedFile(files)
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
    var recalculate by rememberSaveable(trip.id) { mutableStateOf(false) }
    val current = car?.garage?.model
    val model = reviewModel(trip.fuelModel, current, recalculate)
    val fuel = if (data != null && tab == ReviewTab.Fuel) {
        historyValue(trip.id, model, data.signals) {
            runCatching { app.history.fuel(trip, data.signals, model) }
        }
    } else null
    val export = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) app.tripFiles.save(uri, trip)
    }
    CardPage("Trip review", back, action = {
        IconButton({ export.launch("trip.zip") }, enabled = !busy && data != null) {
            Picture(R.drawable.ic_download, "Export trip")
        }
        TripMenu(trip, openNote, editable, delete)
    }) {
        val header: @Composable () -> Unit = {
            TripTime(trip, Modifier.padding(bottom = Layout.gap))
            SegmentedControl(ReviewTab.entries.map { it.name }, tab.ordinal, equalWidths = true) {
                tab = ReviewTab.entries[it]
            }
            Spacer(Modifier.height(Layout.gap))
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (data == null) {
            Note(if (result == null) "Loading trip…" else "Could not read trip data.")
            return@CardPage
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val scrollHeader = maxHeight < 320.dp * LocalDensity.current.fontScale
            Column {
                if (!scrollHeader) header()
                key(tab) {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = Layout.inset)) {
                        if (scrollHeader) item { header() }
                        when (tab) {
                            ReviewTab.Overview -> {
                                item { Summary(trip, data, showGaps) { showGaps = !showGaps } }
                                if (showGaps) items(data.interruptions.size) { i ->
                                    val (time, lost) = data.interruptions[i]
                                    InfoRow(if (lost) "Gap started" else "Resumed", elapsed(time))
                                }
                                item {
                                    Note("Distance and average speed exclude breaks and gaps over 5 seconds.", Modifier.padding(vertical = Layout.gap))
                                    if (data.preview.distance == null) Note("No continuous speed data from a single identifiable source.")
                                    Row(horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
                                        Action("Compare", Modifier.weight(1f), secondary = true, onClick = compare)
                                        Action(if (trip.note.isBlank()) "Add note" else if (editable) "Edit note" else "View note", Modifier.weight(1f),
                                            secondary = true, enabled = canOpenNote(trip.note, editable), onClick = openNote)
                                    }
                                    if (trip.note.isNotBlank()) Note(trip.note, Modifier.padding(top = Layout.gap))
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
                                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = true }.padding(Layout.inset),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Picture(R.drawable.ic_activity, null, tint = MaterialTheme.colorScheme.primary)
                                        Column(Modifier.weight(1f).padding(start = Layout.gap)) {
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
                            }
                            ReviewTab.Fuel -> item {
                                FuelReview(fuel, trip, model, current, car != null, { configuring = true }) {
                                    recalculate = !recalculate
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Summary(trip: Journey, data: Review, expanded: Boolean, toggle: () -> Unit) {
    val distance = data.preview.distance
    GlowCard {
        MetricValue(distance?.let { it.km.fixed(2) } ?: "—", distance?.let { "km" },
            style = MaterialTheme.typography.headlineLarge)
        Note("Distance")
        SpeedTrace(data.preview, trip)
        HorizontalDivider(Modifier.padding(vertical = Layout.gap))
        StatisticsRow(listOf("Duration" to elapsed(trip.duration), "Average speed" to distance.speedText))
    }
    CardTitle("Recording", trip.reason.label)
    PlainCard {
        StatisticsRow(listOf("Speed coverage" to coverage(trip, distance),
            "Values" to whole(trip.samples), "Gaps" to whole(trip.gaps)))
        if (data.interruptions.isNotEmpty()) {
            CardDivider()
            TextButton(toggle, Modifier.fillMaxWidth()) {
                Picture(R.drawable.ic_warning, null, 18, MaterialTheme.colorScheme.tertiary)
                Text(if (expanded) "Hide interruptions" else "Show interruptions", Modifier.padding(start = Layout.related))
            }
        }
    }
}

private fun coverage(trip: Journey, distance: Distance?) =
    if (distance != null && trip.duration > 0) "${(100.0 * distance.covered / trip.duration).fixed(1)}%" else "—"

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
                        Row(Modifier.padding(Layout.gap), verticalAlignment = Alignment.CenterVertically) {
                            Text(letter, Modifier.padding(end = Layout.inset), color = MaterialTheme.colorScheme.primary)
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
                Row(Modifier.fillMaxWidth().padding(vertical = Layout.gap)) {
                    Note("Measurement", Modifier.weight(1.2f))
                    Note("A", Modifier.weight(1f), TextAlign.End)
                    Note("B", Modifier.weight(1f), TextAlign.End)
                }
                HorizontalDivider()
                Comparison("Distance", left.lengthText, right.lengthText)
                Comparison("Duration", elapsed(first.duration), elapsed(second.duration))
                Comparison("Avg. speed", left.speedText, right.speedText)
                Comparison("Coverage", coverage(first, left), coverage(second, right))
                Comparison("Saved values", whole(first.samples), whole(second.samples))
                Comparison("Gaps", whole(first.gaps), whole(second.gaps))
                Comparison("End", first.reason.label, second.reason.label)
                Note("Distance and average speed use covered intervals only. A dash means insufficient data.")
                FooterAction("Choose another trip", onClick = choose)
            }
        }
    }
}

internal fun spokenComparison(label: String, a: String, b: String): String {
    fun spoken(value: String) = if (value == "—") "unavailable" else value
    return "$label. Trip A, ${spoken(a)}. Trip B, ${spoken(b)}."
}

@Composable
private fun Comparison(label: String, a: String, b: String) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = Layout.gap)
        .clearAndSetSemantics { contentDescription = spokenComparison(label, a, b) }) {
        val measure = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleSmall.digits
        val labelWidth = measure.measure(label, MaterialTheme.typography.bodySmall, softWrap = false).size.width
        val valueWidth = maxOf(measure.measure(a, style, softWrap = false).size.width,
            measure.measure(b, style, softWrap = false).size.width)
        val cell = (constraints.maxWidth - with(LocalDensity.current) { 2 * Layout.related.roundToPx() }) / 3.2f
        if (labelWidth <= 1.2f * cell && valueWidth <= cell) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Layout.related), Alignment.CenterVertically) {
                Note(label, Modifier.weight(1.2f))
                for (value in listOf(a, b)) Text(value, Modifier.weight(1f), textAlign = TextAlign.End, style = style)
            }
        } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Layout.fine)) {
            Note(label)
            Text("A   $a", style = style)
            Text("B   $b", style = style)
        }
    }
    HorizontalDivider()
}

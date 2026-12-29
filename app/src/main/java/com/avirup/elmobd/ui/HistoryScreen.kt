package com.avirup.elmobd.ui

import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import com.avirup.elmobd.R
import com.avirup.elmobd.vehicles.VehicleFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.recording.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

// For searching and comparing. Pages show tripStamp or dayAndTime.
internal val Journey.date get() = Instant.ofEpochMilli(started).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

@Composable
internal fun HistoryScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit, garageCar: String? = null, last: Boolean = false) {
    val session = app.scanner.trip
    val state by session.state.collectAsStateWithLifecycle()
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var trips by remember { mutableStateOf<List<Journey>?>(null) }
    var bytes by remember { mutableLongStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val previews = remember(app.history) { LruCache<String, TripPreview>(32) }
    var car by rememberSaveable { mutableStateOf<String?>(null) }
    var choose by remember { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    // Home opens its last trip directly, once.
    var openLast by rememberSaveable { mutableStateOf(last) }
    var compare by rememberSaveable { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(state.opened, state.active, version) {
        if (!state.opened) return@LaunchedEffect
        try {
            val (items, size) = withContext(Dispatchers.IO) { app.history.list() to app.history.storage() }
            trips = items
            bytes = size
            if (openLast) id = items.find { it.started == state.last?.started }?.id
            openLast = false
            if (garageCar == null && items.none { it.car.orEmpty() == car }) car = null
            error = null
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Could not read trip history."
        }
    }
    val all = remember(trips, garageCar) { trips.orEmpty().filter { garageCar == null || it.car == garageCar } }
    val selected = all.find { it.id == id }
    val other = all.find { it.id == compare }
    val up: () -> Unit = {
        if (compare != null) compare = null else if (id != null && !last) id = null else back()
    }
    BackHandler(id != null) { up() }
    if (error != null) AlertDialog(onDismissRequest = { error = null }, text = { Text(error.orEmpty()) },
        confirmButton = { TextButton({ error = null; version++ }) { Text("Reload") } })

    if (selected != null && compare != "") {
        if (other != null) CompareTrips(app.history, selected, other, up) { compare = "" }
        else ReviewTrip(app, files, selected, up, { compare = "" }, !state.active && !busy && !editing) { note ->
            editing = true
            scope.launch {
                try {
                    session.editHistory(selected.id, note)
                    trips = if (note == null) all - selected else all.map {
                        if (it.id == selected.id) it.copy(note = note) else it
                    }
                    if (note == null) id = null
                    version++
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    error = "Could not update this trip."
                } finally {
                    editing = false
                }
            }
        }
        return
    }

    val cars = remember(all) { all.distinctBy { it.car } }
    val stamps = remember(all, ZoneId.systemDefault(), phoneFormats) {
        all.associate { it.id to tripStamp(it.started, it.duration) }
    }
    val months = remember(all, stamps, query, car, id) {
        val term = query.trim()
        all.filter { it.id != id && (car == null || it.car.orEmpty() == car) &&
            (term.isEmpty() || "${it.name} ${stamps.getValue(it.id).run { "$fullDate $range" }} ${it.date} ${it.note}"
                .contains(term, ignoreCase = true)) }
            .groupBy { stamps.getValue(it.id).month }
    }
    if (choose) Picker("Filter by car", listOf("All cars") + cars.map {
        if (it.car == null) "Unassigned" else "${it.name} · ${dayAndTime(it.started)}"
    }, { choose = false }) { car = if (it == 0) null else cars[it - 1].car.orEmpty() }
    CardPage(if (selected == null) "Trips" else "Compare with", up, action = {
        if (garageCar == null && cars.size > 1) IconButton({ choose = true }) {
            Picture(R.drawable.ic_sliders_horizontal, "Filter by car")
        }
        IconButton({ searching = !searching; if (!searching) query = "" }) {
            Picture(R.drawable.ic_search, if (searching) "Close search" else "Search trips")
        }
    }) {
        if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            label = { Text("Car, date or note") })
        if (car != null) TextButton({ car = null }) {
            Text((cars.find { it.car == car }?.name ?: "Unassigned") + "   ×")
        }
        if (state.active) Note("The current trip will appear when saved.")
        if (months.isEmpty()) Note(when {
            !state.opened -> state.message ?: "Opening recordings…"
            trips == null -> "Loading trips…"
            all.isEmpty() -> "No saved trips yet."
            selected != null && all.size == 1 -> "Record another trip to compare."
            else -> "No matching trips."
        }, Modifier.padding(top = 12.dp))
        LazyColumn(Modifier.weight(1f), if (selected == null) list else rememberLazyListState()) {
            for ((month, entries) in months) {
                item { CardTitle(month, if (entries.size == 1) "1 trip" else "${entries.size} trips", above = 8.dp) }
                items(entries, key = { it.id }) { trip ->
                    TripCard(trip, stamps.getValue(trip.id), garageCar == null && car == null && cars.size > 1, load = {
                        previews.get(trip.id) ?: app.history.preview(trip, app.history.signals(trip)).also {
                            previews.put(trip.id, it)
                        }
                    }) {
                        if (selected == null) id = trip.id else compare = trip.id
                    }
                }
            }
            if (garageCar == null && trips != null && selected == null)
                item { Note("%.2f MB in use".format(bytes / 1e6), Modifier.padding(bottom = 12.dp)) }
        }
    }
}

@Composable
internal fun Picker(title: String, options: List<String>, dismiss: () -> Unit, pick: (Int) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 380.dp)) {
            itemsIndexed(options) { i, option ->
                TextButton({ pick(i); dismiss() }, Modifier.fillMaxWidth()) {
                    Text(option, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Cancel") } })
}

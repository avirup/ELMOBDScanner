package com.avirup.elmobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

internal val Journey.date get() = Instant.ofEpochMilli(started).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

@Composable
internal fun HistoryScreen(app: ScannerApp, back: () -> Unit, garageCar: String? = null, last: Boolean = false) {
    val session = app.scanner.trip
    val state by session.state.collectAsStateWithLifecycle()
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var trips by remember { mutableStateOf<List<Journey>?>(null) }
    var bytes by remember { mutableLongStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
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
        if (other != null) CompareTrips(app.history, selected, other, up)
        else ReviewTrip(app, selected, up, { compare = "" }, !state.active && !busy && !editing) { note ->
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
    val visible = remember(all, query, car, id) {
        all.filter { it.id != id && (car == null || it.car.orEmpty() == car) &&
            "${it.name} ${it.date} ${it.note}".contains(query.trim(), ignoreCase = true) }
    }
    if (choose) Picker("Filter by car", listOf("All cars") + cars.map {
        if (it.car == null) "Unassigned" else "${it.name} · ${it.date}"
    }, { choose = false }) { car = if (it == 0) null else cars[it - 1].car.orEmpty() }
    Page(if (selected == null) "Trips" else "Compare with", up,
        if (selected == null) list else rememberLazyListState()) {
        item {
            Note(if (garageCar == null) "${all.size} trips · %.2f MB in use".format(bytes / 1e6) else "${all.size} trips for this car", Modifier.padding(vertical = 12.dp))
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Car, date (YYYY-MM-DD) or note") })
            if (garageCar == null) LinkRow("Filter by car", when (car) {
                null -> "All cars"
                "" -> "Unassigned"
                else -> cars.find { it.car == car }?.name
            }) { choose = true }
            if (state.active) Note("The current trip will appear when saved.")
            if (visible.isEmpty()) Note(when {
                !state.opened -> state.message ?: "Opening recordings…"
                trips == null -> "Loading trips…"
                all.isEmpty() -> "No saved trips yet."
                else -> "No matching trips."
            })
        }
        items(visible, key = { it.id }) { trip ->
            LinkRow("${trip.name} · ${trip.date}", "${elapsed(trip.duration)} · ${trip.reason.label}" +
                if (trip.note.isBlank()) "" else "\n${trip.note.take(90)}") {
                if (selected == null) id = trip.id else compare = trip.id
            }
        }
    }
}

@Composable
internal fun Picker(title: String, options: List<String>, dismiss: () -> Unit, pick: (Int) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 380.dp)) {
            itemsIndexed(options) { i, option -> LinkRow(option) { pick(i); dismiss() } }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Cancel") } })
}

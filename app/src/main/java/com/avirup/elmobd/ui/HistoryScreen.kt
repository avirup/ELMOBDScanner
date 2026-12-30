package com.avirup.elmobd.ui

import android.util.LruCache
import androidx.activity.compose.BackHandler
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
import com.avirup.elmobd.recording.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

// For searching and comparing. Pages show tripStamp or dayAndTime.
internal val Journey.date get() = Instant.ofEpochMilli(started).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

@Composable
internal fun HistoryScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit, garageCar: String? = null) {
    val session = app.scanner.trip
    val state by session.state.collectAsStateWithLifecycle()
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val history = rememberTripBrowser()
    var trips by remember { mutableStateOf<List<Journey>?>(null) }
    var bytes by remember { mutableLongStateOf(0) }
    val previews = remember(app.history) { LruCache<String, TripPreview>(32) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    var compare by rememberSaveable { mutableStateOf<String?>(null) }
    val candidates = key(id) { rememberTripBrowser() }
    var version by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(state.opened, state.active, version) {
        if (!state.opened) return@LaunchedEffect
        try {
            val (items, size) = withContext(Dispatchers.IO) { app.history.list() to app.history.storage() }
            trips = items
            bytes = size
            for (browser in listOf(history, candidates)) {
                if (items.none { it.car.orEmpty() == browser.car }) browser.car = null
            }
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
        if (compare != null) compare = null else if (id != null) id = null else back()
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
    val browser = if (selected == null) history else candidates
    fun resetPosition() { browser.list.requestScrollToItem(0) }
    val months = remember(all, stamps, browser.query, browser.car, selected?.id) {
        tripMonths(all, stamps, browser.query, browser.car, selected?.id)
    }
    if (choose && trips != null) TripFilter(cars, browser.car, { choose = false }) {
        browser.car = it
        choose = false
        resetPosition()
    }
    CardPage(if (selected == null) "Trips" else "Compare with", up, action = {
        if (garageCar == null && cars.size > 1) IconButton({ choose = true }) {
            Picture(R.drawable.ic_sliders_horizontal, "Filter by car")
        }
        IconButton({
            browser.searching = !browser.searching
            if (!browser.searching) {
                browser.query = ""
                resetPosition()
            }
        }) {
            Picture(R.drawable.ic_search, if (browser.searching) "Close search" else "Search trips")
        }
    }) {
        if (selected != null) TripTime(selected, Modifier.padding(bottom = 4.dp))
        TripCriteria(browser, cars, ::resetPosition)
        if (state.active) Note("The current trip will appear when saved.")
        LazyColumn(Modifier.weight(1f), browser.list) {
            if (months.isEmpty()) item {
                when {
                    !state.opened -> Note(state.message ?: "Opening recordings…")
                    trips == null -> Note("Loading trips…")
                    all.isEmpty() -> TripMessage(if (garageCar == null) "No saved trips yet." else "No saved trips for this car.")
                    selected != null && all.size == 1 -> TripMessage("Record another trip to compare.")
                    else -> TripMessage("No matching trips.") { browser.clear(); resetPosition() }
                }
            }
            for ((month, entries) in months) {
                item(key = "month:$month") { CardTitle(month, if (entries.size == 1) "1 trip" else "${entries.size} trips", above = 8.dp) }
                items(entries, key = { it.id }) { trip ->
                    TripCard(trip, stamps.getValue(trip.id), load = {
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

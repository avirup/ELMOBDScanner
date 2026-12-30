package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.Layout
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
import java.time.ZoneId
import kotlinx.coroutines.*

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
    var route by rememberSaveable { mutableStateOf<TripRoute>(TripRoute.Trips) }
    val id = route.primary
    val candidates = key(id) { rememberTripBrowser() }
    var version by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val edit = rememberSaveable(id, saver = TripEdit.saver) { TripEdit() }

    LaunchedEffect(state.opened, state.active, version, garageCar) {
        if (!state.opened) return@LaunchedEffect
        try {
            val (visible, size) = withContext(Dispatchers.IO) { app.history.browse(garageCar) }
            route = route.restored(visible)
            trips = visible
            bytes = size
            for (browser in listOf(history, candidates)) {
                if (visible.none { it.car.orEmpty() == browser.car }) browser.car = null
            }
            error = null
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Could not read trip history."
        }
    }
    val all = trips.orEmpty()
    val selected = all.find { it.id == id }
    val other = (route as? TripRoute.Results)?.let { result -> all.find { it.id == result.second } }
    val up: () -> Unit = {
        val parent = route.parent()
        if (parent == null) back() else route = parent
    }
    BackHandler(id != null) { up() }
    if (error != null && trips != null) AlertDialog(onDismissRequest = { error = null }, text = { Text(error.orEmpty()) },
        confirmButton = { TextButton({ error = null; version++ }) { Text("Reload") } })

    if (selected != null && route !is TripRoute.Candidates) {
        val pick = { route = TripRoute.Candidates(selected.id) }
        if (other != null) {
            CompareTrips(app.history, selected, other, up, pick)
            return
        }
        val available = !state.active && !busy
        fun submit(write: suspend () -> Unit, saved: () -> Unit) {
            if (edit.saving || !available) return
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                if (edit.submit(write)) {
                    saved()
                    version++
                } else if (edit.draft == null) error = "Could not delete this trip."
            }
        }
        ReviewTrip(app, files, selected, up, pick, available && !edit.saving,
            openNote = { edit.change(selected.note) }, delete = {
                submit({ session.deleteTrip(selected.id) }) {
                    trips = trips?.filterNot { it.id == selected.id }
                    if (route.primary == selected.id) route = TripRoute.Trips
                }
            })
        edit.draft?.let { text ->
            NoteEditor(text, selected.note, edit.saving, available, edit.failed,
                change = edit::change, cancel = { edit.change(null) }, save = {
                    submit({ session.saveNote(selected.id, text) }) {
                        trips = trips?.map { if (it.id == selected.id) it.copy(note = text) else it }
                    }
                })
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
        if (selected != null) TripTime(selected, Modifier.padding(bottom = Layout.fine))
        TripCriteria(browser, cars, ::resetPosition)
        if (state.active) Note("The current trip will appear when saved.")
        LazyColumn(Modifier.weight(1f), browser.list) {
            if (months.isEmpty()) item {
                when {
                    !state.opened -> Note(state.message ?: "Opening recordings…")
                    trips == null && error != null -> GlowCard {
                        Text(error.orEmpty())
                        Action("Reload", secondary = true) { error = null; version++ }
                    }
                    trips == null -> Note("Loading trips…")
                    all.isEmpty() -> TripMessage(if (garageCar == null) "No saved trips yet." else "No saved trips for this car.")
                    selected != null && all.size == 1 -> TripMessage("Record another trip to compare.")
                    else -> TripMessage("No matching trips.") { browser.clear(); resetPosition() }
                }
            }
            for ((month, entries) in months) {
                item(key = "month:$month") { CardTitle(month, if (entries.size == 1) "1 trip" else "${whole(entries.size)} trips", above = Layout.related) }
                items(entries, key = { it.id }) { trip ->
                    TripCard(trip, stamps.getValue(trip.id), load = {
                        previews.get(trip.id) ?: app.history.preview(trip, app.history.signals(trip)).also {
                            previews.put(trip.id, it)
                        }
                    }) {
                        route = if (selected == null) TripRoute.Review(trip.id) else TripRoute.Results(selected.id, trip.id)
                    }
                }
            }
            if (garageCar == null && trips != null && selected == null)
                item { Note("${(bytes / 1e6).fixed(2)} MB in use", Modifier.padding(bottom = Layout.gap)) }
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

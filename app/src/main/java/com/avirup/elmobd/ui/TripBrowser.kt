package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import com.avirup.elmobd.R
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.recording.Journey
import com.avirup.elmobd.ui.design.Layout

// Only IDs belong in saved navigation state. Search and scroll stay with each browser.
internal sealed class TripRoute(val primary: String?) : java.io.Serializable {
    data object Trips : TripRoute(null)
    data class Review(val trip: String) : TripRoute(trip)
    data class Candidates(val trip: String) : TripRoute(trip)
    data class Results(val first: String, val second: String) : TripRoute(first)

    fun parent(): TripRoute? = when (this) {
        Trips -> null
        is Review -> Trips
        is Candidates -> Review(trip)
        is Results -> Candidates(first)
    }

    fun restored(items: List<Journey>): TripRoute = when {
        primary == null || items.none { it.id == primary } -> Trips
        this is Results && (second == first || items.none { it.id == second }) -> Candidates(first)
        else -> this
    }
}

internal val Journey.carLabel get() = if (car == null) "Unassigned" else name.ifBlank { "Unnamed car" }

// null means all cars. The empty key groups trips without a saved car.
internal fun tripMonths(trips: List<Journey>, stamps: Map<String, TripStamp>, query: String,
                        car: String?, exclude: String?): Map<String, List<Journey>> {
    val term = query.trim()
    return trips.filter { trip ->
        if (trip.id == exclude || car != null && trip.car.orEmpty() != car) return@filter false
        if (term.isEmpty()) return@filter true
        val stamp = stamps.getValue(trip.id)
        listOf(trip.carLabel, trip.name, "${stamp.fullDate} ${stamp.range}", "${stamp.day} ${stamp.range}",
            stamp.searchDate, trip.note).any { it.contains(term, ignoreCase = true) }
    }.groupBy { stamps.getValue(it.id).month }
}

@Composable
internal fun rememberTripBrowser(): TripBrowser {
    val list = rememberLazyListState()
    val query = rememberSaveable { mutableStateOf("") }
    val searching = rememberSaveable { mutableStateOf(false) }
    val car = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { TripBrowser(list, query, searching, car) }
}

internal class TripBrowser(val list: LazyListState, queryState: MutableState<String>,
                           searchState: MutableState<Boolean>, carState: MutableState<String?>) {
    var query by queryState
    var searching by searchState
    var car by carState

    fun clear() {
        query = ""
        car = null
        searching = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripFilter(cars: List<Journey>, selected: String?, dismiss: () -> Unit, pick: (String?) -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Layout.inset)) {
            Text("Filter by car", style = MaterialTheme.typography.headlineSmall)
            LazyColumn(Modifier.weight(1f, fill = false).selectableGroup()) {
                item { CardChoice("All cars", null, selected == null) { pick(null) } }
                items(cars) { trip ->
                    val key = trip.car.orEmpty()
                    CardChoice(trip.carLabel, trip.car?.let { dayAndTime(trip.started) }, selected == key) { pick(key) }
                }
            }
            Action("Cancel", Modifier.fillMaxWidth().padding(vertical = Layout.gap), secondary = true, onClick = dismiss)
        }
    }
}

@Composable
internal fun TripCriteria(browser: TripBrowser, cars: List<Journey>, resetPosition: () -> Unit) {
    if (browser.searching) {
        Field("Car, date or note", browser.query, Modifier.padding(bottom = Layout.related),
            longest = Int.MAX_VALUE, imeAction = ImeAction.Done, icon = R.drawable.ic_search) {
            browser.query = it
            resetPosition()
        }
    }
    cars.find { it.car.orEmpty() == browser.car }?.let { trip ->
        InputChip(selected = true, onClick = { browser.car = null; resetPosition() },
            label = { Text(trip.carLabel) }, trailingIcon = { Text("×") },
            modifier = Modifier.heightIn(min = Layout.target).semantics { onClick("Remove car filter", null) })
    }
}

@Composable
internal fun TripMessage(message: String, clear: (() -> Unit)? = null) {
    GlowCard(Modifier.padding(vertical = Layout.related)) {
        Text(message, style = MaterialTheme.typography.titleMedium)
        if (clear != null) Action("Clear search and filters", Modifier.fillMaxWidth().padding(top = Layout.gap),
            secondary = true, onClick = clear)
    }
}

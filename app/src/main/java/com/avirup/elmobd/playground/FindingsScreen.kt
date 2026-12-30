package com.avirup.elmobd.playground

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.Shelf
import com.avirup.elmobd.engine.gearing
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.ListCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.TripMessage
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.PlaygroundActions
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.launch

// Meanings with their scores, and the tests that can move them. A running test always shows its own page.
@Composable
internal fun FindingsScreen(scanner: ScannerRepository, record: CarRecord?, file: VehicleFile?, map: CarMap?, shelf: Shelf?, back: () -> Unit,
                            explore: (String, PlannedRun?) -> Unit) {
    if (shelf == null) {
        CardPage("Findings", back) { VisitHint(R.drawable.ic_car_front, "The car is not saved", "Findings belong to a saved car. Save this one in the garage first.") }
        return
    }
    val all by scanner.findings.all.collectAsStateWithLifecycle()
    val problem by scanner.findings.problem.collectAsStateWithLifecycle()
    val saved by scanner.playground.recordings.collectAsStateWithLifecycle()
    val state by scanner.playground.state.collectAsStateWithLifecycle()
    LaunchedEffect(shelf) { shelf.open() }
    LaunchedEffect(shelf, saved, record?.tuning, file) {
        saved?.let { shelf.judge(scanner.playground, it, record?.let { car -> gearing(car.tuning, file) }.orEmpty()) }
    }
    // "t:" and a test, "v:" and the place of a value, or "own".
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val running = state.plan?.test?.id
    LaunchedEffect(running) { if (running != null) opened = "t:$running" }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val found = shelf.of(all)
    if (found == null) {
        CardPage("Findings", back) { problem?.let { TripMessage(it) } ?: Note("Reading…") }
        return
    }
    val items = remember(found.own) { PlaygroundActions.all + found.own }
    val close = { opened = null }
    BackHandler(opened != null && !state.testing, close)
    val value = found.values.find { "v:${it.place}" == opened }
    val test = found.tests.find { "t:${it.id}" == opened }
    when {
        test != null -> TestScreen(scanner, map, shelf, found, test, items, close, explore)
        value != null -> FindingScreen(value, found, items, shelf.run == null, close, { id, on -> scope.launch { shelf.change { now -> now.change(id) { it.copy(promoted = on) } } } }) { opened = "t:$it" }
        opened == "own" -> OwnScreen(found.own, close, { item -> scope.launch { shelf.change { now -> now.copy(own = now.own.filter { it.id != item.id } + item) } } }) { item ->
            scope.launch { shelf.change { now -> now.copy(own = now.own - item) } }
        }
        else -> FindingList(found, problem, back, list) { opened = it }
    }
}

@Composable
internal fun FindingList(found: Findings, problem: String?, back: () -> Unit, list: LazyListState = rememberLazyListState(), open: (String) -> Unit) = CardPage("Findings", back) {
    val items = remember(found.own) { PlaygroundActions.all + found.own }
    val values = remember(found) { found.values.filter { it.meanings.isNotEmpty() }.map { it to it.ranked() }.sortedByDescending { it.second.first().second.rank } }
    LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(bottom = Layout.inset)) {
        problem?.let { item { TripMessage(it) } }
        if (values.isEmpty()) item { VisitHint(R.drawable.ic_search, "No meanings yet", "Record something, ask an LLM about it and read its reply. Then its ideas and tests appear here.") }
        if (found.tests.isNotEmpty()) {
            item(key = "tests") { CardTitle("Tests", found.tests.size.toString()) }
            itemsIndexed(found.tests, key = { _, test -> "t:${test.id}" }) { index, test ->
                ListCard(index, found.tests.size, { open("t:${test.id}") }) {
                    Text(test.title(items), style = MaterialTheme.typography.titleMedium)
                    Note("${test.condition.label} · ${test.state(found)}")
                }
            }
        }
        if (values.isNotEmpty()) item(key = "values") { CardTitle("Meanings", values.size.toString()) }
        itemsIndexed(values, key = { _, (value, _) -> "v:${value.place}" }) { index, (value, ranked) ->
            val (best, score) = ranked.first()
            ListCard(index, values.size, { open("v:${value.place}") }) {
                Text(best.name, style = MaterialTheme.typography.titleMedium)
                Note(value.place.title + if (ranked.size > 1) " · or ${counted(ranked.size - 1, "other meaning")}" else "")
                ScoreBar(score, Modifier.padding(top = Layout.fine, end = Layout.gap))
            }
        }
        item(key = "own") {
            Column {
                CardTitle("Your own actions", found.own.size.toString())
                PlainCard { CardLink("Add or remove an action", "Something in your car that the app does not list", R.drawable.ic_plus) { open("own") } }
            }
        }
    }
}

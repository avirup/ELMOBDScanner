package com.avirup.elmobd.playground

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.Shelf
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.carName
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.savedFile
import com.avirup.elmobd.ui.savedMainEcu
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Part { Home, Cars, Scan, Watch, Recordings, Values, Findings, Hidden, Runs, Ask, Reply }

// The connected car, otherwise any saved one. Opening it asks the car nothing.
@Composable
internal fun PlaygroundScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit, explore: (String, PlannedRun?) -> Unit,
                              share: (String, String) -> Unit) {
    val scanner = app.scanner
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val recordings by scanner.playground.recordings.collectAsStateWithLifecycle()
    val session by scanner.playground.state.collectAsStateWithLifecycle()
    val findings by scanner.findings.all.collectAsStateWithLifecycle()
    // A running recording is always the first thing to see.
    var part by rememberSaveable { mutableStateOf(scanner.playground.state.value.let { if (it.scanning) Part.Scan else if (it.testing) Part.Findings else if (it.recording) Part.Watch else Part.Home }) }
    // The open run of the hidden readings experiment. The pages of the loop belong to it as long as it is open.
    var run by rememberSaveable { mutableStateOf(scanner.playground.state.value.plan?.test?.id?.let { test ->
        findings.values.flatMap { it.hidden }.find { one -> one.found.tests.any { it.id == test } }?.id }) }
    val home: () -> Unit = {
        part = if (run == null || part == Part.Runs) Part.Home else Part.Runs
        if (part == Part.Home) run = null
    }
    BackHandler(part != Part.Home && !session.testing) { home() }
    val shared by app.sharedReply.collectAsStateWithLifecycle()
    // A running test keeps the screen.
    LaunchedEffect(shared != null, session.testing) { if (shared != null && !session.testing) part = Part.Reply }

    // The driver's choice. Without one it is the connected car, or the one that was seen last.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val other = chosen?.takeIf { it != current }?.let { cars?.get(it) }
    val answering = connection.car is CarState.Answering
    val live = answering && other == null
    val record = if (live) current?.let { cars?.get(it) } else other ?: cars?.values?.maxByOrNull { it.lastSeen ?: 0L }
    if (part == Part.Recordings) {
        RecordingsScreen(scanner, { part = Part.Home }, share)
        return
    }
    if (part == Part.Home && !live && record == null) {
        NoCarMap(cars == null, recordings?.size, back) { part = it }
        return
    }
    if (part == Part.Cars) {
        CarsScreen(cars?.values.orEmpty().toList(), files, recordings.orEmpty(), current.takeIf { answering }, record?.id, { part = Part.Home }) {
            chosen = it
            run = null
            part = Part.Home
        }
        return
    }
    val file = if (live) selected?.file else record?.savedFile(files)
    val shelf = remember(record?.id, run) { record?.let { Shelf(scanner.findings, it.id, run) } }
    LaunchedEffect(record?.id) { record?.let { scanner.findings.open(it.id) } }
    when (part) {
        Part.Values, Part.Hidden -> return ValuesScreen(scanner, shelf, file, part == Part.Hidden) { home() }
        Part.Ask -> return AskScreen(scanner, record, file, shelf, { home() }, share)
        Part.Reply -> return ReplyScreen(app, record, file, { home() }) { place ->
            run = place.run
            part = Part.Findings
        }
        Part.Runs -> return RunsScreen(scanner, record, file, run, { run = it }, { home() }, { part = it }, share)
        else -> {}
    }
    val searches = record?.id?.let { findings[it] }?.searches.orEmpty()
    // A map must never stay on the screen under the name of another car.
    val map = key(if (live) found.vehicle else record?.id) {
        produceState<CarMap?>(null, live, found.takeIf { live }, main, selected, record?.facts, record?.savedMainEcu, files, searches) {
            value = withContext(Dispatchers.Default) {
                if (live) CarMap.of(found, (main as? MainEcu.Found)?.ecu, selected?.file, searches = searches)
                else record?.let { CarMap.of(it.facts.restored(VehicleScope()), it.savedMainEcu, it.savedFile(files), searches = searches) }
            }
        }.value
    }
    if (part == Part.Scan) {
        BlockScanScreen(scanner, record, map, live) { part = Part.Home }
        return
    }
    if (part == Part.Watch) {
        WatchScreen(scanner, map.takeIf { live }, { part = Part.Home }) { explore(it, null) }
        return
    }
    if (part == Part.Findings) {
        FindingsScreen(scanner, record, file, map.takeIf { live }, shelf, { home() }, explore)
        return
    }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val ecu = map?.ecus?.find { it.address == opened }
    BackHandler(ecu != null) { opened = null }
    if (ecu != null) CarMapScreen(ecu, live, record?.id?.let { findings[it] }?.promoted(ecu.address).orEmpty()) { opened = null }
    else PlaygroundHome(carName(record, selected?.file.takeIf { live }, files), live, map, recordings?.size, searches,
        cars?.size.takeIf { !session.running } ?: 0, back, { part = it }) { opened = it }
}

@Composable
private fun NoCarMap(loading: Boolean, saved: Int?, back: () -> Unit, go: (Part) -> Unit) = CardPage("Playground", back) {
    if (loading) Note("Reading your cars…")
    else VisitHint(R.drawable.ic_flask, "No car yet", "Connect to a car once. Then you can explore everything it offers, also without a connection.")
    if (saved != null && saved > 0) Explore(0, saved, false, false, emptyList(), go)
}

// "known" is false without a car. Then only the recordings can be opened.
@Composable
private fun Explore(blocks: Int, saved: Int?, known: Boolean, live: Boolean, searches: List<BlockSearch>, go: (Part) -> Unit) {
    CardTitle("Explore")
    PlainCard {
        if (known) {
            CardLink("Look for blocks", when {
                searches.any { it.end == null } -> "Not finished. ${counted(searches.sumOf { it.blocks.size }, "block")} found so far"
                searches.isNotEmpty() -> "${counted(searches.sumOf { it.blocks.size }, "block")} found"
                else -> "Finds what this car offers beyond the standard readings"
            }, R.drawable.ic_scan_line) { go(Part.Scan) }
            CardDivider()
            CardLink("Watch and record", if (live) "${counted(blocks, "block")} known. See live bytes and record them" else "Needs the car", R.drawable.ic_activity) { go(Part.Watch) }
            CardDivider()
        }
        CardLink("Recordings", saved?.let { if (it == 0) "None yet" else "$it saved" }, R.drawable.ic_file) { go(Part.Recordings) }
        if (known && saved != null && saved > 0) {
            CardDivider()
            CardLink("Values", "What each value does, and which known reading it follows", R.drawable.ic_search) { go(Part.Values) }
        }
    }
    if (!known || saved == null || saved == 0) return
    CardTitle("Find meanings")
    PlainCard {
        CardLink("Ask an LLM", "Share what was measured. It suggests meanings and tests", R.drawable.ic_route) { go(Part.Ask) }
        CardDivider()
        CardLink("Read a reply", "Paste, open or share it to this app", R.drawable.ic_download) { go(Part.Reply) }
        CardDivider()
        CardLink("Findings and tests", "Meanings with their evidence, and guided tests", R.drawable.ic_flask) { go(Part.Findings) }
    }
    CardTitle("Can it be trusted?")
    PlainCard {
        CardLink("Check the method", "Hides known values and looks for them in the recordings", R.drawable.ic_check) { go(Part.Hidden) }
        CardDivider()
        CardLink("Check the whole loop", "Works on every car. Hides known readings and lets an LLM find them", R.drawable.ic_check) { go(Part.Runs) }
    }
}

@Composable
internal fun PlaygroundHome(name: String, live: Boolean, map: CarMap?, saved: Int?, searches: List<BlockSearch>, cars: Int, back: () -> Unit,
                            go: (Part) -> Unit, open: (String) -> Unit) =
    CardPage("Playground", back, "$name · ${if (live) "Connected" else "Not connected"}") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            if (cars > 1) PlainCard(Modifier.padding(bottom = Layout.gap)) { CardLink("Another car", "$cars saved. Their data opens without a connection", R.drawable.ic_car_front) { go(Part.Cars) } }
            if (map == null) Note("Reading…")
            else if (map.ecus.isEmpty()) VisitHint(R.drawable.ic_flask, "Nothing known yet",
                if (live) "The car is still being asked what it offers." else "Connect to this car to see what it offers.")
            else {
                GlowCard {
                    Text("What this car offers", style = MaterialTheme.typography.titleMedium)
                    StatisticsRow(map.totals)
                    Note("Readings can be decoded. Those without a formula, and most of each block, still have to be explained.")
                }
                CardTitle("ECUs", map.ecus.size.toString())
                PlainCard {
                    map.ecus.forEachIndexed { index, ecu ->
                        if (index > 0) CardDivider()
                        CardLink(ecu.title, ecu.summary, R.drawable.ic_cpu) { open(ecu.address) }
                    }
                }
            }
            Explore(map?.ecus.orEmpty().sumOf { it.blocks.size }, saved, true, live, searches, go)
        }
    }

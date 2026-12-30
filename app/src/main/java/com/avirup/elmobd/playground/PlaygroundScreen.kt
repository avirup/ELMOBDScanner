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
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Part { Home, Watch, Recordings, Values, Hidden, Ask, Reply }

// The connected car, otherwise the saved one that was seen last. Opening it asks the car nothing.
@Composable
internal fun PlaygroundScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit, explore: (String) -> Unit,
                              share: (String, String) -> Unit) {
    val scanner = app.scanner
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val recordings by scanner.playground.recordings.collectAsStateWithLifecycle()
    // A running recording is always the first thing to see.
    var part by rememberSaveable { mutableStateOf(if (scanner.playground.state.value.recording) Part.Watch else Part.Home) }
    BackHandler(part != Part.Home) { part = Part.Home }
    val shared by app.sharedReply.collectAsStateWithLifecycle()
    LaunchedEffect(shared != null) { if (shared != null) part = Part.Reply }

    val live = connection.car is CarState.Answering
    val record = if (live) current?.let { cars?.get(it) } else cars?.values?.maxByOrNull { it.lastSeen ?: 0L }
    if (part == Part.Recordings) {
        RecordingsScreen(scanner, { part = Part.Home }, share)
        return
    }
    if (part == Part.Home && !live && record == null) {
        NoCarMap(cars == null, recordings?.size, back) { part = it }
        return
    }
    val file = if (live) selected?.file else record?.savedFile(files)
    when (part) {
        Part.Values, Part.Hidden -> return ValuesScreen(scanner, record?.id, file, part == Part.Hidden) { part = Part.Home }
        Part.Ask -> return AskScreen(scanner, record, file, { part = Part.Home }, share)
        Part.Reply -> return ReplyScreen(app, record, file, { part = Part.Home }) { part = Part.Home }
        else -> {}
    }
    // A map must never stay on the screen under the name of another car.
    val map = key(if (live) found.vehicle else record?.id) {
        produceState<CarMap?>(null, live, found.takeIf { live }, main, selected, record?.facts, record?.savedMainEcu, files) {
            value = withContext(Dispatchers.Default) {
                if (live) CarMap.of(found, (main as? MainEcu.Found)?.ecu, selected?.file)
                else record?.let { CarMap.of(it.facts.restored(VehicleScope()), it.savedMainEcu, it.savedFile(files)) }
            }
        }.value
    }
    if (part == Part.Watch) {
        WatchScreen(scanner, map.takeIf { live }, { part = Part.Home }, explore)
        return
    }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val ecu = map?.ecus?.find { it.address == opened }
    BackHandler(ecu != null) { opened = null }
    if (ecu != null) CarMapScreen(ecu, live) { opened = null }
    else PlaygroundHome(carName(record, selected?.file.takeIf { live }, files), live, map, recordings?.size, back, { part = it }) { opened = it }
}

@Composable
private fun NoCarMap(loading: Boolean, saved: Int?, back: () -> Unit, go: (Part) -> Unit) = CardPage("Playground", back) {
    if (loading) Note("Reading your cars…")
    else VisitHint(R.drawable.ic_flask, "No car yet", "Connect to a car once. Then you can explore everything it offers, also without a connection.")
    if (saved != null && saved > 0) Explore(0, saved, false, go)
}

// "known" is false without a car. Then only the recordings can be opened.
@Composable
private fun Explore(blocks: Int, saved: Int?, known: Boolean, go: (Part) -> Unit) {
    CardTitle("Explore")
    PlainCard {
        if (blocks > 0) {
            CardLink("Watch blocks", "See live bytes and record them. ${counted(blocks, "block")} known", R.drawable.ic_activity) { go(Part.Watch) }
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
        CardLink("Check the method", "Hides the vehicle file and looks for its values", R.drawable.ic_check) { go(Part.Hidden) }
    }
}

@Composable
internal fun PlaygroundHome(name: String, live: Boolean, map: CarMap?, saved: Int?, back: () -> Unit,
                            go: (Part) -> Unit, open: (String) -> Unit) =
    CardPage("Playground", back, "$name · ${if (live) "Connected" else "Not connected"}") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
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
            Explore(map?.ecus.orEmpty().sumOf { it.blocks.size }, saved, true, go)
        }
    }

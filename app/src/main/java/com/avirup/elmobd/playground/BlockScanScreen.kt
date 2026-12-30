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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.FullCheck
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.idCount
import com.avirup.elmobd.engine.toAsk
import com.avirup.elmobd.ui.Bar
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.KeepScreenOn
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.historyValue
import com.avirup.elmobd.ui.whole
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.SearchEnd
import kotlinx.coroutines.launch

// Looks for the blocks of any car. What it found stays readable without a connection.
@Composable
internal fun BlockScanScreen(scanner: ScannerRepository, record: CarRecord?, map: CarMap?, live: Boolean, back: () -> Unit) {
    val session = scanner.playground
    val state by session.state.collectAsStateWithLifecycle()
    val trip by scanner.trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val all by scanner.findings.all.collectAsStateWithLifecycle()
    val trouble by scanner.findings.problem.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var refused by remember { mutableStateOf(false) }
    // Turning the screen off ends the connection, and with it the scan.
    if (state.scanning) KeepScreenOn()
    LaunchedEffect(state.scanning) { if (state.scanning) refused = false }

    val protocol = (found.protocol as? Evidence.Known)?.value
    val problem = when {
        !live -> NOT_THIS_CAR
        record == null -> "Save this car in the garage first."
        else -> watchProblem(state, trip, connection.car is CarState.Answering, found.identity.complete)
            ?: "This car uses an older connection. Its own blocks cannot be read, only the standard readings.".takeIf { protocol?.isCan != true }
    }
    val saved = record?.let { all[it.id] }?.searches.orEmpty()
    val names = map?.ecus.orEmpty().associate { it.address to it.title }
    // A connected car also shows the ECUs that were never tried.
    val addresses = (if (live && protocol?.isCan == true) names.keys else emptySet()) + saved.map { it.ecu }
    val searches = remember(saved, addresses) { addresses.flatMap { ecu -> listOf(0x21, 0x22).map { service ->
        saved.find { it.ecu == ecu && it.service == service } ?: BlockSearch(ecu, service)
    } } }
    // The first count takes a moment. After that it is quick enough for every change.
    val ready = historyValue(Unit) { idCount(0x21) + idCount(0x22) } != null
    val rest = if (ready) remember(searches) { searches.associate { it.name to it.toAsk(FullCheck(0)) } } else emptyMap()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val one = searches.find { it.name == opened }.takeIf { ready }
    BackHandler(one != null) { opened = null }
    if (one != null) BlockCheckPage(one, names[one.ecu] ?: "ECU ${one.ecu}", problem, { opened = null }) { check ->
        opened = null
        scope.launch { refused = !scanner.checkBlocks(one.ecu, one.service, check) }
    }
    else BlockScanPage(state, searches, rest, names, problem, trouble ?: "The scan could not start. Try again.".takeIf { refused }, back,
        { opened = it.name }, { scope.launch { refused = !scanner.findBlocks() } }) { session.stop() }
}

private val BlockSearch.name get() = "$ecu/$service"

// "rest" counts the numbers that were never tried, by the name of the search.
@Composable
internal fun BlockScanPage(state: PlaygroundState, searches: List<BlockSearch>, rest: Map<String, Int>, ecus: Map<String, String>, problem: String?,
                           trouble: String?, back: () -> Unit, open: (BlockSearch) -> Unit, start: () -> Unit, stop: () -> Unit) {
    val begun = searches.any { it.tried.size > 0 }
    val done = searches.isNotEmpty() && searches.all { it.end != null }
    CardPage("Look for blocks", back, footer = {
        if (state.scanning) FooterAction("Stop", onClick = stop)
        else {
            problem?.let { Note(it) }
            // Then only the services are left to open.
            if (!done) FooterAction(if (begun) "Go on" else "Start", enabled = problem == null, onClick = start)
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            if (!state.scanning) (trouble ?: state.message)?.let { Note(it, Modifier.padding(vertical = Layout.related)) }
            GlowCard {
                val scan = state.scan
                if (state.scanning) {
                    Text(scan?.let { "${ecus[it.ecu] ?: "ECU ${it.ecu}"}, ${it.now?.let { now -> "block $now" } ?: "service %02X".format(it.service)}" } ?: "Starting…", style = MaterialTheme.typography.titleMedium)
                    if (scan != null) {
                        Column(Modifier.padding(vertical = Layout.gap)) { Bar(scan.asked.toFloat() / scan.total, MaterialTheme.colorScheme.primary) }
                        StatisticsRow(listOf("Blocks" to scan.found.toString(), "Tried" to "${whole(scan.asked)} of ${whole(scan.total)}", "Left" to left(scan.leftMs)))
                    }
                    Note("Keep the app open and the car standing. You can stop and go on later.")
                } else if (done) {
                    Text("The quick search is finished", style = MaterialTheme.typography.titleMedium)
                    Note("Open a service to check all the rest, to choose where to start, or to check again.")
                } else {
                    Text("Works on every car with a CAN connection", style = MaterialTheme.typography.titleMedium)
                    Note("The app asks each ECU for blocks that no list names, one after the other. It only reads, and never unlocks or changes anything.")
                    Note("Let the car stand. This takes about 15 minutes for each ECU, so let the engine run outdoors, or stop in between to spare the battery.", Modifier.padding(top = Layout.fine))
                    Note("Newer cars have 65,536 possible numbers. The app tries the usual ones and looks around each hit, so a few blocks can be missed. Open a service to check all of them.", Modifier.padding(top = Layout.fine))
                }
            }
            for ((ecu, own) in searches.groupBy { it.ecu }) {
                CardTitle(ecus[ecu] ?: "ECU $ecu", counted(own.sumOf { it.blocks.size }, "block"))
                PlainCard {
                    own.sortedBy { it.service }.forEachIndexed { index, search ->
                        if (index > 0) CardDivider()
                        val label = "Service %02X, ${counted(search.blocks.size, "block")}".format(search.service)
                        val words = search.words(rest[search.name])
                        if (search.end == SearchEnd.NotOffered) MapRow(label, words, "")
                        else CardLink(label, words.joinToString(" · "), R.drawable.ic_search) { open(search) }
                    }
                }
            }
        }
    }
}

package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.Bar
import com.avirup.elmobd.ui.CardDivider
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
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.CarRecord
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
    BlockScanPage(state, record?.let { all[it.id] }?.searches.orEmpty(), map?.ecus.orEmpty().associate { it.address to it.title },
        problem, trouble ?: "The scan could not start. Try again.".takeIf { refused }, back,
        { again -> scope.launch { refused = !scanner.findBlocks(again) } }) { session.stop() }
}

@Composable
internal fun BlockScanPage(state: PlaygroundState, searches: List<BlockSearch>, ecus: Map<String, String>, problem: String?, trouble: String?,
                           back: () -> Unit, start: (Boolean) -> Unit, stop: () -> Unit) {
    val open = searches.any { it.end == null }
    val done = searches.isNotEmpty() && !open
    CardPage("Look for blocks", back, footer = {
        if (state.scanning) FooterAction("Stop", onClick = stop)
        else {
            problem?.let { Note(it) }
            FooterAction(if (open) "Go on" else if (done) "Look again" else "Start", enabled = problem == null) { start(done) }
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            if (!state.scanning) (trouble ?: state.message)?.let { Note(it, Modifier.padding(vertical = Layout.related)) }
            GlowCard {
                val scan = state.scan
                if (state.scanning) {
                    Text(scan?.let { "${ecus[it.ecu] ?: "ECU ${it.ecu}"}, service %02X".format(it.service) } ?: "Starting…", style = MaterialTheme.typography.titleMedium)
                    if (scan != null) {
                        Column(Modifier.padding(vertical = Layout.gap)) { Bar(scan.asked.toFloat() / scan.total, MaterialTheme.colorScheme.primary) }
                        StatisticsRow(listOf("Blocks" to scan.found.toString(), "Tried" to "${scan.asked} of ${scan.total}", "Left" to left(scan.leftMs)))
                    }
                    Note("Keep the app open and the car standing. You can stop and go on later.")
                } else {
                    Text("Works on every car with a CAN connection", style = MaterialTheme.typography.titleMedium)
                    Note("The app asks each ECU for blocks that no list names, one after the other. It only reads, and never unlocks or changes anything.")
                    Note("Let the car stand. This takes about 15 minutes for each ECU, so let the engine run outdoors, or stop in between to spare the battery.", Modifier.padding(top = Layout.fine))
                    Note("Newer cars have 65,536 possible numbers. The app tries the usual ones and looks around each hit, so a few blocks can be missed.", Modifier.padding(top = Layout.fine))
                }
            }
            for ((ecu, own) in searches.groupBy { it.ecu }) {
                CardTitle(ecus[ecu] ?: "ECU $ecu", counted(own.sumOf { it.blocks.size }, "block"))
                PlainCard {
                    own.sortedBy { it.service }.forEachIndexed { index, search ->
                        if (index > 0) CardDivider()
                        MapRow("Service %02X".format(search.service), search.words, search.blocks.size.toString())
                    }
                }
            }
            if (open && !state.scanning) Action("Start again", Modifier.fillMaxWidth().padding(top = Layout.gap), secondary = true, enabled = problem == null) { start(true) }
        }
    }
}

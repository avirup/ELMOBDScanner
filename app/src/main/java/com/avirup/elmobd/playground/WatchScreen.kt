package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.engine.Block
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.LiveBlock
import com.avirup.elmobd.engine.PlaygroundPhase
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.ROAD_SPEED
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.engine.Wanted
import com.avirup.elmobd.ui.Ask
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.Field
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.KeepScreenOn
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.Tick
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.digits
import com.avirup.elmobd.ui.elapsed

private val speedKey = ValueKey(null, ROAD_SPEED)

// Has the car as long as it is open. A recording goes on after it was closed.
@Composable
internal fun WatchScreen(scanner: ScannerRepository, map: CarMap?, back: () -> Unit, record: (String) -> Unit) {
    val session = scanner.playground
    val state by session.state.collectAsStateWithLifecycle()
    val live by session.live.collectAsStateWithLifecycle()
    val trip by scanner.trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val readings by scanner.readings.collectAsStateWithLifecycle()
    Ask(scanner, remember { Wanted(setOf(speedKey)) })
    KeepScreenOn()

    val protocol = (found.protocol as? Evidence.Known)?.value
    val offered = remember(map, protocol) { if (map == null || protocol == null) emptyList() else map.blocks(protocol) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var label by rememberSaveable { mutableStateOf("") }
    val marks = chosen?.split(" ")?.toSet() ?: offered.take(2).map { it.mark }.toSet()
    val blocks = offered.filter { it.mark in marks }
    LaunchedEffect(session, state.ready, state.scanning, trip.active, trip.scanning, trip.opening, blocks, map != null) { if (map != null) session.watch(blocks) }
    DisposableEffect(session) { onDispose { session.leave() } }

    val speed = readings[speedKey]
    val moving = speed != null && !speed.stale && (((speed.sample as? Evidence.Known)?.value as? MeasuredValue.Number)?.value ?: 0.0) > 0
    WatchPage(state, offered, marks, live, map?.ecus.orEmpty().associate { it.address to it.title }, label, moving,
        watchProblem(state, trip, connection.car is CarState.Answering, found.identity.complete) ?: NOT_THIS_CAR.takeIf { map == null && !state.recording }, back,
        choose = { block, on -> chosen = (if (on) marks + block.mark else marks - block.mark).joinToString(" ") },
        name = { label = it }, record = { record(label) }, stop = { session.stop() })
}

// On the move, a recording shows nothing to tap except Stop.
@Composable
internal fun WatchPage(state: PlaygroundState, offered: List<Block>, marks: Set<String>, live: Map<Block, LiveBlock>, ecus: Map<String, String>,
                       label: String, moving: Boolean, problem: String?, back: () -> Unit, choose: (Block, Boolean) -> Unit,
                       name: (String) -> Unit, record: () -> Unit, stop: () -> Unit) =
    CardPage("Watch blocks", back.takeUnless { moving && state.recording }, footer = {
        if (state.recording) FooterAction("Stop recording", enabled = state.phase != PlaygroundPhase.Saving, onClick = stop)
        else {
            val hint = problem ?: if (moving) "Stop the car before you start a recording." else null
            hint?.let { Note(it) }
            FooterAction("Record", R.drawable.ic_record, enabled = hint == null, onClick = record)
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset),
            verticalArrangement = Arrangement.spacedBy(Layout.related)) {
            if (state.recording) GlowCard {
                Text(state.phase.label, style = MaterialTheme.typography.titleMedium)
                Text(elapsed(state.elapsed), style = MaterialTheme.typography.headlineLarge.digits)
                if (state.label.isNotEmpty()) Note(state.label)
                Note(countdown(state) ?: "It goes on with the screen off. Trips and scans wait until it is stopped.")
            } else {
                state.message?.let { Note(it) }
                if (offered.isEmpty()) VisitHint(R.drawable.ic_activity, "No block to watch",
                    problem ?: "No block of this car is known yet. Look for blocks first. A recording made now holds only the known readings, which is enough for Check the whole loop.")
                if (offered.isNotEmpty() || problem == null) Field("What will you do?", label, hint = "For example: idle, then rev", longest = 80, imeAction = ImeAction.Done, change = name)
            }
            val shown = if (state.recording) state.blocks else offered
            if (shown.isNotEmpty()) CardTitle("Blocks", shown.size.toString(), above = Layout.related)
            for (block in shown) {
                val on = state.recording || block.mark in marks
                BlockCard(block, ecus[block.ecu] ?: "ECU ${block.ecu}", on, live[block].takeIf { on && state.running },
                    if (state.recording) null else { next -> choose(block, next) })
            }
        }
    }

@Composable
private fun BlockCard(block: Block, ecu: String, on: Boolean, live: LiveBlock?, choose: ((Boolean) -> Unit)?) = GlowCard {
    val title = "Block ${block.request.wire}"
    val note = "$ecu · ${counted(block.bytes, "byte")}"
    if (choose != null) Tick(title, on, note = note, change = choose)
    else {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Note(note)
    }
    if (on) {
        if (live != null && live.bytes.isNotEmpty()) ByteRow(live.bytes, live.changed, live.fresh, Modifier.padding(vertical = Layout.related))
        Note(words(live))
    }
}

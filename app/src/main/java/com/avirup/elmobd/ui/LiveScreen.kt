package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.engine.Capability
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.engine.Reading
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

// A list key must be something Android can save.
private val Capability.listKey get() = "$ecu ${measurement.id}"

@Composable
internal fun LiveScreen(scanner: ScannerRepository, list: LazyListState, back: () -> Unit, record: () -> Unit, graph: (ValueKey) -> Unit) {
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val readings by scanner.readings.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val engine = (main as? MainEcu.Found)?.ecu
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val model = current?.let { cars?.get(it)?.garage?.model }
    val fuel = remember(capabilities, engine, model) { LiveFuel(capabilities, engine, model) }
    // The main ECU first, each in the order of the formula file.
    val groups = remember(capabilities, engine) {
        capabilities.distinctBy { it.listKey }.groupBy { it.ecu }.toList().sortedBy { (ecu, _) -> ecu != engine }
    }

    // Only what is on the screen is asked, once scrolling has settled.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(scanner, groups, owner, fuel) {
        val byKey = groups.flatMap { it.second }.associateBy { it.listKey }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.key } }.distinctUntilChanged().collectLatest { visible ->
                delay(300.milliseconds)
                val extra = if ("fuel" in visible) fuel.keys else emptyList()
                scanner.want(visible.mapNotNull { byKey[it]?.key }.toSet() + extra)
            }
        }
    }
    // Not when the list above only grows, because that would blank the values already shown.
    LifecycleStartEffect(scanner, owner) {
        onStopOrDispose { scanner.want(emptySet()) }
    }
    KeepScreenOn()

    Page("Live data", back, list, header = { RecordingControls(scanner, record) }) {
        item { MainEcuQuestion(scanner) }
        if (fuel.keys.isNotEmpty()) item("fuel") { fuel.Show(readings) }
        if (groups.isEmpty()) item {
            val panel = panel(PhoneState.Ready, connection, if (connection.active) "One moment." else "Connect on the Home screen first.", null)
            Text(panel.title, Modifier.padding(top = 24.dp), style = MaterialTheme.typography.titleMedium)
            Note(if (connection.car is CarState.Answering) "No readings yet." else panel.note, Modifier.padding(top = 4.dp))
        }
        for ((ecu, values) in groups) {
            if (groups.size > 1) item("ECU $ecu") { Section(if (ecu == engine) "Main ECU $ecu" else "ECU $ecu") }
            items(values, key = { it.listKey }) { ValueRow(it, readings[it.key]) { graph(it.key) } }
        }
    }
}

@Composable
private fun ValueRow(capability: Capability, reading: Reading?, graph: () -> Unit) {
    val shown = readingText(capability.measurement, reading?.sample, reading?.stale ?: false, reading?.pace ?: Pace.Normal)
    val color = if (shown.old || !shown.isValue) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Column {
        // Only a number has a line.
        val touch = if (capability.measurement.unit == null) Modifier else Modifier.clickable(onClickLabel = "Show graph", onClick = graph)
        Row(Modifier.fillMaxWidth().then(touch).heightIn(min = 60.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(capability.measurement.name, style = MaterialTheme.typography.bodyMedium)
                if (!capability.confirmed) Note("Not checked against a known value")
                shown.note?.let { Note(it) }
                if (shown.old) Note("Old value")
            }
            Text(shown.text, Modifier.weight(0.7f), color, textAlign = TextAlign.End,
                style = if (shown.unit != null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall)
            shown.unit?.let { Note(it, Modifier.padding(start = 6.dp)) }
        }
        HorizontalDivider()
    }
}

// Asked only when several ECUs could run the engine. The answer is saved with the car.
@Composable
internal fun MainEcuQuestion(scanner: ScannerRepository) {
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val candidates = (main as? MainEcu.Open)?.candidates.orEmpty().sorted()
    if (candidates.size < 2) return
    Column(Modifier.padding(vertical = 12.dp)) {
        Text("Which ECU runs the engine?", style = MaterialTheme.typography.titleMedium)
        Note("The app cannot tell. The one with the most readings usually does.")
        for (ecu in candidates) Action("$ecu · ${capabilities.count { it.ecu == ecu }} readings", Modifier.padding(top = 8.dp), secondary = true) {
            scanner.chooseMainEcu(ecu)
        }
    }
}

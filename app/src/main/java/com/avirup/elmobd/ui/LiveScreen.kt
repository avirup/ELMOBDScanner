package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.dashboard.GaugeScale
import com.avirup.elmobd.dashboard.TREND_SPAN
import com.avirup.elmobd.dashboard.Trace
import com.avirup.elmobd.dashboard.generalScale
import com.avirup.elmobd.dashboard.line
import com.avirup.elmobd.dashboard.lineRange
import com.avirup.elmobd.dashboard.liveTrace
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.ui.design.Layout
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun LiveScreen(app: ScannerApp, list: LazyListState, back: () -> Unit, record: () -> Unit, graph: (ValueKey) -> Unit) {
    val scanner = app.scanner
    val phone = phoneLink(app)
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val readings = scanner.readings.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val engine = (main as? MainEcu.Found)?.ecu
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    // The main ECU first, each in the order of the formula file.
    val groups = remember(capabilities, engine) {
        capabilities.distinctBy { it.listKey }.groupBy { it.ecu }.toList().sortedBy { (ecu, _) -> ecu != engine }
    }

    val context = LocalContext.current
    val orders = remember(context, current, list, groups) {
        groups.map { (ecu, values) -> ecu to LiveOrder(context, current, list, values) }
    }

    // Only what is on the screen is asked, once scrolling has settled.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(scanner, groups, owner, list) {
        val byKey = groups.flatMap { it.second }.associateBy { it.listKey }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.key } }.distinctUntilChanged().collectLatest { visible ->
                delay(300.milliseconds)
                scanner.want(visible.mapNotNull { byKey[it]?.key }.toSet())
            }
        }
    }
    // Not when the list above only grows, because that would blank the values already shown.
    LifecycleStartEffect(scanner, owner) {
        onStopOrDispose { scanner.want(emptySet()) }
    }
    KeepScreenOn()

    Page("Live data", back, list, header = { RecordingNotice(scanner) },
        action = { LiveAction(liveControl(app, phone, record)) }) {
        item { MainEcuQuestion(scanner) }
        if (groups.isEmpty()) item {
            val panel = panel(phone.state, connection, adapterNote(phone.name), null)
            Text(panel.title, Modifier.padding(top = Layout.section), style = MaterialTheme.typography.titleMedium)
            Note(if (connection.car is CarState.Answering) "No readings yet." else panel.note, Modifier.padding(top = Layout.fine))
        }
        for ((ecu, order) in orders) {
            item("ECU $ecu") { CardTitle(if (ecu == engine) "Main ECU $ecu" else "ECU $ecu", above = Layout.related) }
            val rows = order.rows
            itemsIndexed(rows, key = { _, value -> value.listKey }) { index, value ->
                MovableReading(order, value, index, rows.size) {
                    val reading by remember(readings, value.key) { derivedStateOf { readings.value[value.key] } }
                    val measurement = value.measurement
                    val shown = liveValue(measurement, reading)
                    MeasurementRow(measurement.name, shown, measurement.unit != null, value.confirmed, Modifier.weight(1f),
                        { graph(value.key) }) {
                        val trace by liveTrace(scanner.history, value.key, TREND_SPAN)
                        Sparkline(trace, measurement, shown.old || !shown.isValue)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Sparkline(trace: Trace, measurement: Measurement, muted: Boolean) {
    val scale = remember(measurement) {
        generalScale(measurement.id, measurement).let { GaugeScale(it.start, it.endInclusive) }
    }
    val colors = MaterialTheme.colorScheme
    val ink = if (muted) colors.onSurfaceVariant else colors.primary
    Canvas(Modifier.fillMaxWidth().padding(top = Layout.fine).height(32.dp)) {
        val range = lineRange(trace.points.map { it.value }, scale)
        val pad = 3.dp.toPx()
        line(trace.points, trace.now, TREND_SPAN, range.start, range.endInclusive,
            Rect(pad, pad, size.width - pad, size.height - pad), ink, 1.7.dp.toPx())
    }
}

// Asked only when several ECUs could run the engine. The answer is saved with the car.
@Composable
internal fun MainEcuQuestion(scanner: ScannerRepository) {
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val candidates = (main as? MainEcu.Open)?.candidates.orEmpty().sorted()
    if (candidates.size < 2) return
    Column(Modifier.padding(vertical = Layout.gap)) {
        Text("Which ECU runs the engine?", style = MaterialTheme.typography.titleMedium)
        Note("The app cannot tell. The one with the most readings usually does.")
        for (ecu in candidates) Action("$ecu · ${capabilities.count { it.ecu == ecu }} readings", Modifier.padding(top = Layout.related), secondary = true) {
            scanner.chooseMainEcu(ecu)
        }
    }
}

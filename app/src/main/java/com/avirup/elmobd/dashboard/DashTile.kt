package com.avirup.elmobd.dashboard

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.Gear
import com.avirup.elmobd.engine.LiveHistory
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.engine.gaugeLimits
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

// One live tile. It does not respond to touch.
@Composable
internal fun DashTile(scanner: ScannerRepository, tile: Tile, style: DashStyle) {
    if (tile.id == GEAR) {
        val gear by liveGear(scanner)
        InstrumentFace(gearState(tile, gear), style, accent(tile, style), Modifier.fillMaxSize())
        return
    }
    val readings by scanner.readings.collectAsStateWithLifecycle()
    val tuning by scanner.tuning.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val reading = readings[tile.key]
    val measurement = reading?.capability?.measurement ?: MeasurementCatalogue.standard.find(tile.id)
    val state = tileState(tile, measurement, reading?.let { Seen(it.sample, it.stale, it.pace) }, gaugeLimits(tile.id, tuning, selected?.file))
    if (state.face == Face.Trend) {
        val trace by liveTrace(scanner.history, reading?.capability?.key, TREND_SPAN)
        InstrumentFace(state, style, accent(tile, style), Modifier.fillMaxSize()) { trace }
    } else InstrumentFace(state, style, accent(tile, style), Modifier.fillMaxSize())
}

@Composable
private fun liveGear(scanner: ScannerRepository) = liveValue(Gear(), scanner, read = scanner::gear)

@Composable
internal fun liveTrace(history: LiveHistory, key: ValueKey?, span: Duration): State<Trace> {
    if (key == null) return remember { mutableStateOf(Trace()) }
    return liveValue(Trace(), history, key, span) { Trace(history.points(key, span), history.now) }
}

// Frames stop when the app leaves the foreground.
@Composable
private fun <T> liveValue(initial: T, vararg keys: Any, read: () -> T): State<T> {
    val result = remember(*keys) { mutableStateOf(initial) }
    LaunchedEffect(*keys) {
        while (true) {
            withFrameNanos { }
            result.value = read()
            delay(200.milliseconds)
        }
    }
    return result
}

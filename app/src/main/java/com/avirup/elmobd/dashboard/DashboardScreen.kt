package com.avirup.elmobd.dashboard

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.engine.ENGINE_SPEED
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.ROAD_SPEED
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.engine.Wanted
import com.avirup.elmobd.ui.Ask
import com.avirup.elmobd.ui.KeepScreenOn
import com.avirup.elmobd.ui.active
import com.avirup.elmobd.vehicles.VehicleFile

// Only while nothing moves: disconnected, or at a fresh speed of zero. Never during a trip.
internal fun mayEdit(connection: ScannerState, recording: Boolean, speed: Seen?): Boolean {
    if (recording) return false
    if (!connection.active) return true
    val value = (speed?.sample as? Evidence.Known)?.value as? MeasuredValue.Number
    return speed != null && !speed.stale && value?.value == 0.0
}

// What a layout needs. The speed is always needed, because editing depends on it. A gear can need both speeds.
internal fun asked(layout: List<Tile>): Set<ValueKey> = buildSet {
    layout.mapTo(this) { it.key }
    add(ValueKey(null, ROAD_SPEED))
    if (layout.any { it.id == GEAR }) add(ValueKey(null, ENGINE_SPEED))
}

@Composable
internal fun DashboardScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit, record: () -> Unit) {
    val scanner = app.scanner
    val saved by app.dashboards.dashboards.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val readings by scanner.readings.collectAsStateWithLifecycle()
    val trip by scanner.trip.state.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    val speed = readings[ValueKey(null, ROAD_SPEED)]?.let { Seen(it.sample, it.stale, it.pace) }
    val allowed = mayEdit(connection, trip.active, speed)
    LaunchedEffect(allowed) { if (!allowed) editing = false }

    val dashboards = saved ?: return
    val style = dashboards.style
    HoldScreen(dashboards.turn)
    HideBars()
    val full = fullScreen()
    // Without the bars only the camera is in the way. The header goes around it at the top.
    val edges = if (full) WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom) else WindowInsets.safeDrawing
    val side = 10.dp
    val hole = if (full) cameraHole(with(LocalDensity.current) { side.roundToPx() + edges.getLeft(this, LocalLayoutDirection.current) }) else null
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(style.background)).windowInsetsPadding(edges).padding(horizontal = side)) {
        val at = LayoutKey(style, wide = maxWidth > maxHeight)
        val layout = dashboards.layout(at)
        Ask(scanner, remember(layout) { Wanted(asked(layout)) })
        if (editing && allowed) key(at) {
            Box(Modifier.windowInsetsPadding(WindowInsets.displayCutout)) {
                DashboardEditor(scanner, at, layout, { next -> app.dashboards.change { it.with(at, next) } }) { editing = false }
            }
        } else Column(Modifier.fillMaxSize()) {
            DashboardHeader(app, dashboards, files, at.wide, hole, allowed, back, record) { editing = true }
            val grid = DashGrid(at.wide)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val width = maxWidth / grid.cols
                val height = maxHeight / grid.rows
                for ((i, tile) in layout.withIndex()) key(at, i, tile) {
                    Box(Modifier.offset(width * tile.x, height * tile.y).size(width * tile.w, height * tile.h).padding(2.dp)) {
                        DashTile(scanner, tile, style)
                        if (tile.face != Face.Dial && tile.y > 0) HorizontalDivider()
                    }
                }
            }
        }
    }
}

// False beside another app, where the phone keeps its bars.
@Composable
private fun fullScreen(): Boolean {
    // Entering or leaving split screen changes the configuration.
    LocalConfiguration.current
    return (LocalContext.current as? Activity)?.isInMultiWindowMode != true
}

// The bars of the phone take more room than the header. A swipe from the edge shows them for a moment, over the gauges.
@Composable
private fun HideBars() {
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity) {
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            if (activity?.isChangingConfigurations != true) bars?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

// Keeps the screen on and in the chosen position. Afterwards it follows the phone again.
@Composable
private fun HoldScreen(turn: Turn) {
    val activity = LocalContext.current as? Activity
    LaunchedEffect(activity, turn) {
        activity?.requestedOrientation = when (turn) {
            Turn.Upright -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Turn.Sideways -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Turn.Automatic -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }
    DisposableEffect(activity) {
        onDispose {
            if (activity != null && !activity.isChangingConfigurations) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    KeepScreenOn()
}

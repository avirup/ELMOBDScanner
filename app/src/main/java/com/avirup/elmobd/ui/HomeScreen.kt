package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.scanner.BluetoothState
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

private class Tile(val title: String, val icon: Int, val screen: Screen)

private val tiles = listOf(
    Tile("Dashboard", R.drawable.ic_gauge, Screen.Dashboard), Tile("Live data", R.drawable.ic_activity, Screen.Live),
    Tile("Diagnostics", R.drawable.ic_scan_line, Screen.Diagnostics), Tile("Trips", R.drawable.ic_route, Screen.History),
    Tile("Garage", R.drawable.ic_car_front, Screen.Car), Tile("Settings", R.drawable.ic_settings, Screen.Settings)
)

@Composable
internal fun HomeScreen(app: ScannerApp, files: List<VehicleFile>, refused: Boolean, pages: PhonePages, open: (Screen) -> Unit) {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    val connection by app.scanner.connection.collectAsStateWithLifecycle()
    val selected by app.scanner.selectedFile.collectAsStateWithLifecycle()
    val cars by app.scanner.cars.collectAsStateWithLifecycle()
    val current by app.scanner.currentCar.collectAsStateWithLifecycle()
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val discovery by app.scanner.discovered.collectAsStateWithLifecycle()

    val adapter = (bluetooth as? BluetoothState.Ready)?.paired?.find { it.address == chosen?.address }
    val adapterName = adapter?.name ?: chosen?.name
    val answering = connection.car is CarState.Answering
    val name = carName(current?.let { cars?.get(it) }, selected?.file, files)
    val phone = phoneState(bluetooth, adapter != null)
    val panel = homePanel(phone, connection, adapterNote(adapterName), name, refused)
    val run: (PanelAction) -> Unit = { action ->
        when (action) {
            PanelAction.Allow -> pages.allow()
            PanelAction.AppSettings -> pages.appSettings()
            PanelAction.CheckAgain -> app.bluetooth.refresh()
            PanelAction.OpenBluetooth, PanelAction.Pair -> pages.bluetooth()
            PanelAction.Choose -> open(Screen.Adapter)
            PanelAction.Connect, PanelAction.TryAgain -> adapter?.let(app.connection::connect)
            PanelAction.Cancel, PanelAction.Disconnect -> app.connection.disconnect()
        }
    }

    HomeLayout(if (answering) name else "No car connected", open) {
        HomeCard(trip, panel, phone, adapterName, connection.car,
            discoveryComplete = discovery.identity.complete, hasCar = current != null,
            run = run, record = pages.record, stop = { app.scanner.trip.stop() }) { open(Screen.Car) }
    }
}

@Composable
internal fun HomeLayout(title: String, open: (Screen) -> Unit, card: @Composable () -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Layout.inset)) {
        val half = (maxWidth - Layout.gap) / 2
        val wide = maxWidth >= 568.dp && maxWidth > maxHeight && half >= 280.dp * scale
        val tileArea = if (wide) half else maxWidth
        val columns = if (tileArea >= Layout.tileWidth * (2 * scale) + Layout.gap) 2 else 1
        val available = maxHeight - Layout.inset - if (wide) Layout.inset else Layout.header + homeCardHeight + Layout.gap
        val rows = tiles.size / columns
        val height = ((available - Layout.gap * (rows - 1)) / rows).coerceIn(Layout.tile, 176.dp)
        val summary: @Composable () -> Unit = {
            Box(Modifier.heightIn(min = Layout.header), contentAlignment = Alignment.CenterStart) {
                Text(title, style = MaterialTheme.typography.headlineMedium)
            }
            card()
        }
        val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)
        if (wide) Row(page, horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
            Column(Modifier.weight(1f)) { summary() }
            Tiles(columns, height, Modifier.weight(1f).padding(top = Layout.inset), open)
        } else Column(page) {
            summary()
            Tiles(columns, height, Modifier.padding(top = Layout.gap), open)
        }
    }
}

@Composable
private fun Tiles(columns: Int, height: Dp, modifier: Modifier, open: (Screen) -> Unit) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
        for (group in tiles.chunked(columns)) {
            Row(Modifier.fillMaxWidth().heightIn(min = height).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
                for (tile in group) {
                    NavigationTile(tile.title, tile.icon, Modifier.weight(1f).fillMaxHeight()) { open(tile.screen) }
                }
            }
        }
    }

@Composable
private fun phoneState(state: BluetoothState, adapterFound: Boolean): PhoneState {
    // Unknown is normal for a moment. When it stays, Android refused.
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        waited = false
        if (state == BluetoothState.Unknown) {
            delay(1.seconds)
            waited = true
        }
    }
    return when (state) {
        BluetoothState.Unknown -> if (waited) PhoneState.Refused else PhoneState.Checking
        BluetoothState.Missing -> PhoneState.NoBluetooth
        BluetoothState.NeedsPermission -> PhoneState.NeedsPermission
        BluetoothState.Off -> PhoneState.Off
        is BluetoothState.Ready -> if (adapterFound) PhoneState.Ready
            else if (state.paired.none { likelyObd(it.name) }) PhoneState.NothingPaired else PhoneState.NothingChosen
    }
}

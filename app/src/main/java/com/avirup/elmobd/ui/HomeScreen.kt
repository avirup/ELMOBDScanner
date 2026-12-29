package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.TripSummary
import com.avirup.elmobd.scanner.BluetoothState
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
            PanelAction.Choose, PanelAction.Change -> open(Screen.Adapter)
            PanelAction.Connect, PanelAction.TryAgain -> adapter?.let(app.connection::connect)
            PanelAction.Search -> app.scanner.search()
            PanelAction.Cancel, PanelAction.Disconnect -> app.connection.disconnect()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth > maxHeight
        // The tiles share what the usual card leaves. A taller card scrolls the page and never shrinks them.
        val room = if (wide) maxHeight else maxHeight - homeCardHeight - 160.dp
        val tile = (room / 3).coerceIn(100.dp, 160.dp)
        val title: @Composable () -> Unit = {
            Box(Modifier.heightIn(min = 64.dp), contentAlignment = Alignment.CenterStart) {
                Text(if (answering) name else "No car connected", style = MaterialTheme.typography.headlineMedium)
            }
        }
        val card: @Composable () -> Unit = {
            HomeCard(app.scanner, panel, phone, adapterName, run, pages.record) { open(Screen.Car) }
        }
        val last: @Composable () -> Unit = { trip.last?.let { LastTrip(it) { open(Screen.LastTrip) } } }
        val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
        if (wide) Row(page, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                title()
                card()
                last()
            }
            Tiles(tile, Modifier.weight(1f), open)
        } else Column(page) {
            title()
            card()
            Tiles(tile, Modifier.padding(vertical = 8.dp), open)
            last()
        }
    }
}

@Composable
private fun Tiles(height: Dp, modifier: Modifier, open: (Screen) -> Unit) = Column(modifier) {
    tiles.chunked(2).forEachIndexed { index, pair ->
        if (index > 0) HorizontalDivider()
        // As tall as the taller one of both, so that large text fits.
        Row(Modifier.heightIn(min = height).height(IntrinsicSize.Min)) {
            for ((side, tile) in pair.withIndex()) {
                if (side > 0) VerticalDivider(Modifier.padding(vertical = 18.dp))
                Column(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) { open(tile.screen) }.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Picture(tile.icon, null, 38, MaterialTheme.colorScheme.primary)
                    Text(tile.title, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}

// The reason is shown only when the trip did not end as it should.
@Composable
private fun LastTrip(trip: TripSummary, open: () -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.clickable(onClickLabel = "Open trip", role = Role.Button, onClick = open).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Picture(R.drawable.ic_route, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("Last trip", style = MaterialTheme.typography.titleSmall)
                Note(dayAndTime(trip.started) + if (trip.reason.complete) "" else " · ${trip.reason.label}")
            }
            Text(roughly(trip.durationMs), style = MaterialTheme.typography.labelLarge)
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
            else if (state.paired.isEmpty()) PhoneState.NothingPaired else PhoneState.NothingChosen
    }
}

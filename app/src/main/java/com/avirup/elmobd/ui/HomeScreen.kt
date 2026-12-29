package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.homeNote
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.scanner.BluetoothState
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

@Composable
internal fun HomeScreen(app: ScannerApp, files: List<VehicleFile>, refused: Boolean, pages: PhonePages, open: (Screen) -> Unit) {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    val connection by app.scanner.connection.collectAsStateWithLifecycle()
    val selected by app.scanner.selectedFile.collectAsStateWithLifecycle()
    val cars by app.scanner.cars.collectAsStateWithLifecycle()
    val current by app.scanner.currentCar.collectAsStateWithLifecycle()
    val review by app.scanner.identityReview.collectAsStateWithLifecycle()
    val discovery by app.scanner.discovered.collectAsStateWithLifecycle()
    val scan by app.scanner.diagnostics.state.collectAsStateWithLifecycle()
    val scans by app.scanner.diagnostics.scans.collectAsStateWithLifecycle()

    val adapter = (bluetooth as? BluetoothState.Ready)?.paired?.find { it.address == chosen?.address }
    val adapterName = adapter?.name ?: chosen?.name ?: "Adapter"
    val answering = connection.car is CarState.Answering
    val name = carName(current?.let { cars?.get(it) }, selected?.file, files)
    val phone = phoneState(bluetooth, adapter != null)
    val panel = panel(phone, connection, adapterName, name, refused)
    val run: (PanelAction) -> Unit = { action ->
        when (action) {
            PanelAction.Allow -> pages.allow()
            PanelAction.AppSettings -> pages.appSettings()
            PanelAction.CheckAgain -> app.bluetooth.refresh()
            PanelAction.OpenBluetooth, PanelAction.Pair -> pages.bluetooth()
            PanelAction.Choose -> open(Screen.Adapter)
            PanelAction.Connect, PanelAction.TryAgain -> adapter?.let(app.connection::connect)
            PanelAction.Search -> app.scanner.search()
            PanelAction.Cancel, PanelAction.Disconnect -> app.connection.disconnect()
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.heightIn(min = 80.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (answering) name else "No car connected", style = MaterialTheme.typography.headlineMedium)
                if (answering && selected?.byApp == true) Note("Selected automatically")
            }
            IconButton({ open(Screen.Settings) }) { Picture(R.drawable.ic_sliders_horizontal, "Settings") }
        }
        ConnectionCard(panel, phone.radioOn, connection is ScannerState.Connected, answering, adapterName, run)
        if (answering && discovery.identity.complete && current == null) {
            LinkRow("Confirm vehicle in Garage", if (review == null) "Choose a car to link its trips" else "Review vehicle identifiers") { open(Screen.Car) }
        }
        RecordingControls(app.scanner, pages.record, summary = true)
        LinkRow("Trip history", "Review, compare and export") { open(Screen.History) }
        LinkRow("Diagnostics", homeNote(scan.running, latest(scans, current))) { open(Screen.Diagnostics) }
        LinkRow("Adapter", chosen?.let { it.name ?: "Without a name" } ?: "None chosen") { open(Screen.Adapter) }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Tile("Dashboard", R.drawable.ic_gauge, Modifier.weight(1f)) { open(Screen.Dashboard) }
            Tile("Live data", R.drawable.ic_activity, Modifier.weight(1f)) { open(Screen.Live) }
            Tile("Garage", R.drawable.ic_car_front, Modifier.weight(1f)) { open(Screen.Car) }
        }
    }
}

private val PhoneState.radioOn get() = this == PhoneState.Ready || this == PhoneState.NothingChosen || this == PhoneState.NothingPaired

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

@Composable
private fun ConnectionCard(panel: Panel, radio: Boolean, linked: Boolean, answering: Boolean, adapter: String, run: (PanelAction) -> Unit) =
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(17.dp)) {
            Text(panel.title, style = MaterialTheme.typography.headlineSmall)
            Note(panel.note, Modifier.padding(top = 4.dp))
            // Buttons have their own line, so large text never squeezes them.
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                panel.action?.let { Action(it.label, secondary = it == PanelAction.Cancel || it == PanelAction.Disconnect) { run(it) } }
                panel.second?.let { Action(it.label, secondary = true) { run(it) } }
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stage("Bluetooth", R.drawable.ic_bluetooth, radio)
                Link(linked, Modifier.weight(1f))
                Stage(adapter, R.drawable.ic_cable, linked)
                Link(answering, Modifier.weight(1f))
                Stage("ECU", R.drawable.ic_cpu, answering)
            }
        }
    }

@Composable
private fun Link(ready: Boolean, modifier: Modifier) = HorizontalDivider(modifier.padding(bottom = 24.dp),
    color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)

@Composable
private fun Stage(name: String, icon: Int, ready: Boolean) {
    val color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Picture(icon, if (ready) "Ready" else "Waiting", tint = color)
        Text(name, Modifier.padding(top = 6.dp), color, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Tile(title: String, icon: Int, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.heightIn(min = 110.dp).clickable(role = Role.Button, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Picture(icon, null, 31)
        Text(title, Modifier.padding(top = 7.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
    }

package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.VehicleFile

private val tiles = listOf(
    Destination("Dashboard", R.drawable.ic_gauge, Screen.Dashboard), Destination("Live data", R.drawable.ic_activity, Screen.Live),
    Destination("Diagnostics", R.drawable.ic_scan_line, Screen.Diagnostics), Destination("Trips", R.drawable.ic_route, Screen.History),
    Destination("Garage", R.drawable.ic_car_front, Screen.Car), Destination("Settings", R.drawable.ic_settings, Screen.Settings),
    Destination("Playground", R.drawable.ic_flask, Screen.Playground)
)

@Composable
internal fun HomeScreen(app: ScannerApp, files: List<VehicleFile>, refused: Boolean, pages: PhonePages, open: (Screen) -> Unit) {
    val phone = phoneLink(app)
    val connection by app.scanner.connection.collectAsStateWithLifecycle()
    val selected by app.scanner.selectedFile.collectAsStateWithLifecycle()
    val cars by app.scanner.cars.collectAsStateWithLifecycle()
    val current by app.scanner.currentCar.collectAsStateWithLifecycle()
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val discovery by app.scanner.discovered.collectAsStateWithLifecycle()

    val answering = connection.car is CarState.Answering
    val name = carName(current?.let { cars?.get(it) }, selected?.file, files)
    val panel = homePanel(phone.state, connection, adapterNote(phone.name), name, refused)
    val run: (PanelAction) -> Unit = { action ->
        when (action) {
            PanelAction.Allow -> pages.allow()
            PanelAction.AppSettings -> pages.appSettings()
            PanelAction.CheckAgain -> app.bluetooth.refresh()
            PanelAction.OpenBluetooth, PanelAction.Pair -> pages.bluetooth()
            PanelAction.Choose -> open(Screen.Adapter)
            PanelAction.Connect, PanelAction.TryAgain -> phone.connect()
            PanelAction.Cancel, PanelAction.Disconnect -> app.connection.disconnect()
        }
    }

    HomeLayout(if (answering) name else "No car connected", open) {
        HomeCard(trip, panel, phone.state, phone.name, connection.car,
            discoveryComplete = discovery.identity.complete, hasCar = current != null,
            run = run, record = pages.record, stop = { app.scanner.trip.stop() }) { open(Screen.Car) }
    }
}

@Composable
internal fun HomeLayout(title: String, open: (Screen) -> Unit, card: @Composable () -> Unit) {
    SummaryLayout(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Layout.inset),
        Layout.header + homeCardHeight, wideInset = Layout.inset, summary = {
            Box(Modifier.heightIn(min = Layout.header), contentAlignment = Alignment.CenterStart) {
                Text(title, style = MaterialTheme.typography.headlineMedium)
            }
            card()
        }) { available -> NavigationGrid(tiles, available, open) }
}

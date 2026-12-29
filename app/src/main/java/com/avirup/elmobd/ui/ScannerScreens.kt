package com.avirup.elmobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.check.CheckScreen
import com.avirup.elmobd.dashboard.DashboardScreen
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Back always leads to the parent.
internal enum class Screen { Home, History, LastTrip, Diagnostics, Adapter, Dashboard, Live, Graph, Car, File, Settings, Log, Licences, Check;
    val parent get() = when (this) {
        Graph -> Live
        File -> Car
        Log, Licences, Check -> Settings
        else -> Home
    }
}

// What only the activity can do. "share" takes a file name and the text.
class PhonePages(val record: () -> Unit, val allow: () -> Unit, val appSettings: () -> Unit, val bluetooth: () -> Unit, val share: (String, String) -> Unit)

@Composable
fun ScannerScreens(app: ScannerApp, refused: Boolean, pages: PhonePages) {
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    // Two strings, because Android can only save simple things.
    var graph by rememberSaveable { mutableStateOf("" to "") }
    // Here, so that Live data is at the same place after a graph.
    val list = rememberLazyListState()
    val files by produceState(emptyList<VehicleFile>()) { value = withContext(Dispatchers.IO) { BundledFiles.all } }
    // Home and Settings both lead to the adapters.
    var adapterFrom by rememberSaveable { mutableStateOf(Screen.Home) }
    val open: (Screen) -> Unit = navigate@{ next ->
        if ((next == Screen.Adapter || next == Screen.Check) && app.scanner.trip.state.value.active) {
            android.widget.Toast.makeText(app, "Stop recording first", android.widget.Toast.LENGTH_SHORT).show()
            return@navigate
        }
        if (next == Screen.Check && app.scanner.diagnostics.state.value.running) {
            android.widget.Toast.makeText(app, "Stop the scan first", android.widget.Toast.LENGTH_SHORT).show()
            return@navigate
        }
        // Both use the adapter, and it serves only one at a time.
        if (next == Screen.Check) app.connection.disconnect()
        if (screen == Screen.Check) app.check.stop()
        if (next == Screen.Adapter) adapterFrom = screen
        screen = next
    }
    val back = { open(if (screen == Screen.Adapter) adapterFrom else screen.parent) }
    BackHandler(screen != Screen.Home) { back() }
    ScannerTheme {
        Box(Modifier.fillMaxSize()) {
            when (screen) {
                Screen.Home -> HomeScreen(app, files, refused, pages, open)
                Screen.History -> HistoryScreen(app, files, back)
                Screen.LastTrip -> HistoryScreen(app, files, back, last = true)
                Screen.Diagnostics -> DiagnosticsScreen(app, back, pages.share)
                Screen.Adapter -> AdapterPicker(app, pages, back)
                Screen.Dashboard -> DashboardScreen(app, files, back, pages.record)
                Screen.Live -> LiveScreen(app.scanner, files, list, back, pages.record) { key ->
                    graph = key.ecu.orEmpty() to key.id
                    open(Screen.Graph)
                }
                Screen.Graph -> GraphScreen(app.scanner, ValueKey(graph.first, graph.second), files, back, pages.record)
                Screen.Car -> GarageScreen(app, files, back) { open(Screen.File) }
                // For the connected car. Garage has its own page for any saved one.
                Screen.File -> {
                    val selected by app.scanner.selectedFile.collectAsStateWithLifecycle()
                    FileScreen(files, selected?.file, back, app.scanner::choose)
                }
                Screen.Settings -> SettingsScreen(app, back, open)
                Screen.Log -> LogScreen(app.log, back, pages.share)
                Screen.Licences -> LicenceScreen(files, back)
                Screen.Check -> CheckScreen(app.bluetooth, app.check, refused, pages.allow, pages.appSettings, pages.bluetooth) {
                    pages.share("adapter-check.txt", it)
                }
            }
            SelectionNotice(app.scanner, app.noticeTimer, Modifier.align(Alignment.BottomCenter)) { open(Screen.File) }
        }
    }
}

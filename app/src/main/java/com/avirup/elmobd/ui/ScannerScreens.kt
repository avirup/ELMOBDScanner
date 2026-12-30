package com.avirup.elmobd.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.avirup.elmobd.engine.StorageProblem
import com.avirup.elmobd.ui.design.Layout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.dashboard.DashboardScreen
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.playground.PlaygroundScreen
import com.avirup.elmobd.ui.design.ScannerTheme
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

// Back always leads to the parent.
internal enum class Screen { Home, History, Diagnostics, Adapter, Dashboard, Live, Graph, Car, File, Playground, Settings, Appearance, Log, Licences;
    val parent get() = when (this) {
        Graph -> Live
        File -> Car
        Appearance, Log, Licences -> Settings
        else -> Home
    }
}

private val liveScreens = setOf(Screen.Dashboard, Screen.Live, Screen.Graph)

// What only the activity can do. "share" takes a file name and the text, and "explore"
// records in the Playground, with the driver's words for it, or runs a guided test.
class PhonePages(val record: () -> Unit, val allow: () -> Unit, val appSettings: () -> Unit, val bluetooth: () -> Unit, val share: (String, String) -> Unit,
                 val explore: (String, PlannedRun?) -> Unit)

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
        if (next == Screen.Adapter && app.scanner.recording) {
            android.widget.Toast.makeText(app, "Stop recording first", android.widget.Toast.LENGTH_SHORT).show()
            return@navigate
        }
        if (next == Screen.Adapter) adapterFrom = screen
        screen = next
    }
    val back = { open(if (screen == Screen.Adapter) adapterFrom else screen.parent) }
    BackHandler(screen != Screen.Home) { back() }
    val exploring by remember { app.scanner.playground.state.map { it.running }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(app.scanner.playground.state.value.running)
    val appearance by app.themes.state.collectAsStateWithLifecycle()
    val settingsScroll = rememberScrollState()
    LaunchedEffect(appearance.failed) {
        if (appearance.failed) {
            Toast.makeText(app, "Could not save theme. Restored ${appearance.preset.name}.", Toast.LENGTH_LONG).show()
            app.themes.acknowledge()
        }
    }
    // A shared reply goes straight to its page.
    val reply by app.sharedReply.collectAsStateWithLifecycle()
    LaunchedEffect(reply != null) { if (reply != null) screen = Screen.Playground }
    ScannerTheme(dashboard = screen == Screen.Dashboard, preset = appearance.preset) {
        StorageFrame(app, screen) {
            if (exploring && screen in liveScreens) PlaygroundRunning(if (screen == Screen.Dashboard) "Dashboard" else "Live data", back,
                { open(Screen.Playground) }) { app.scanner.playground.stop() }
            else when (screen) {
                Screen.Home -> HomeScreen(app, files, refused, pages, open)
                Screen.History -> HistoryScreen(app, files, back)
                Screen.Diagnostics -> DiagnosticsScreen(app, back, pages.share)
                Screen.Adapter -> AdapterPicker(app, pages, back)
                Screen.Dashboard -> DashboardScreen(app, files, back, pages.record)
                Screen.Live -> LiveScreen(app.scanner, list, back, pages.record) { key ->
                    graph = key.ecu.orEmpty() to key.id
                    open(Screen.Graph)
                }
                Screen.Graph -> GraphScreen(app.scanner, ValueKey(graph.first, graph.second), back, pages.record)
                Screen.Car -> GarageScreen(app, files, back) { open(Screen.File) }
                // For the connected car. Garage has its own page for any saved one.
                Screen.File -> {
                    val selected by app.scanner.selectedFile.collectAsStateWithLifecycle()
                    FileScreen(files, selected?.file, back, app.scanner::choose)
                }
                Screen.Playground -> PlaygroundScreen(app, files, back, pages.explore, pages.share)
                Screen.Settings -> SettingsScreen(app, appearance.preset, settingsScroll, back, open)
                Screen.Appearance -> ThemePicker(appearance.preset, back, app.themes::choose)
                Screen.Log -> LogScreen(app.log, back, pages.share)
                Screen.Licences -> LicenceScreen(files, back)
            }
            SelectionNotice(app.scanner, app.noticeTimer, Modifier.align(Alignment.BottomCenter)) { open(Screen.File) }
        }
    }
}

@Composable
private fun StorageFrame(app: ScannerApp, screen: Screen, content: @Composable BoxScope.() -> Unit) {
    val problem by app.scanner.storageProblem.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        if (screen != Screen.Dashboard && problem == StorageProblem.NotSaved) {
            StorageWarning(app.scanner::retryStorage)
        }
        Box(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
private fun StorageWarning(retry: () -> Unit) {
    Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .padding(horizontal = Layout.inset).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically) {
        Text("Changes to cars or adapters are unsaved. Check phone storage.", Modifier.weight(1f),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Action("Retry", secondary = true, onClick = retry)
    }
}

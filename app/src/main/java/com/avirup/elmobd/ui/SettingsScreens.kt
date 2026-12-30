package com.avirup.elmobd.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import com.avirup.elmobd.ui.design.AppPreset
import com.avirup.elmobd.ui.design.Layout
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.BuildConfig
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.WireEvent
import com.avirup.elmobd.scanner.ConnectionLog
import com.avirup.elmobd.scanner.line
import com.avirup.elmobd.scanner.connectionReport
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsScreen(app: ScannerApp, preset: AppPreset, scroll: ScrollState, back: () -> Unit, open: (Screen) -> Unit) {
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    CardPage("Settings", back) {
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(bottom = 20.dp)) {
            CardTitle("Connection", above = 6.dp)
            PlainCard {
                CardLink("Adapter", chosen?.let { it.name ?: "Without a name" } ?: "None chosen", R.drawable.ic_cable) { open(Screen.Adapter) }
                CardDivider()
                CardLink("Connection log", "From the last connection", R.drawable.ic_activity) { open(Screen.Log) }
            }
            CardTitle("Appearance")
            PlainCard {
                CardLink("App theme", preset.name, R.drawable.ic_palette) { open(Screen.Appearance) }
            }
            CardTitle("About")
            PlainCard {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picture(R.drawable.ic_info, null, 22, MaterialTheme.colorScheme.primary)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text("ELM OBD 2", style = MaterialTheme.typography.bodyMedium)
                        Note(version)
                    }
                }
                CardDivider()
                CardLink("Licences", "Font, icons and vehicle files", R.drawable.ic_file) { open(Screen.Licences) }
            }
        }
    }
}

private val version = "${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE} · ${BuildConfig.COMMIT}"

@Composable
internal fun LogScreen(log: ConnectionLog, back: () -> Unit, share: (String, String) -> Unit) {
    var events by remember { mutableStateOf(log.all()) }
    val scope = rememberCoroutineScope()
    val small = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    CardPage("Connection log", back, action = {
        TextButton({
            events = log.all()
            list.requestScrollToItem(0)
        }) { Text("Refresh") }
    }, footer = {
        FooterAction("Share log", enabled = events.isNotEmpty()) {
            val snapshot = events
            scope.launch {
                val text = withContext(Dispatchers.Default) { connectionReport(snapshot, version, "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}") }
                share("connection-log.txt", text)
            }
        }
    }) {
        PlainCard(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxWidth(), list, contentPadding = PaddingValues(Layout.gap),
                verticalArrangement = Arrangement.spacedBy(Layout.related)) {
                item {
                    Note("Newest first · Milliseconds since app start. The log resets when the app closes or reconnects.")
                }
                item {
                    Note("Sharing omits the VIN and Bluetooth address. The on-screen log may show private details.")
                }
                if (events.isEmpty()) item { Text("Nothing yet.", style = MaterialTheme.typography.titleMedium) }
                items(events.asReversed()) {
                    Text(it.line(), style = small, color = when (it.kind) {
                        WireEvent.Kind.Sent -> colors.primary
                        WireEvent.Kind.Received -> colors.onSurface
                        else -> colors.onSurfaceVariant
                    })
                }
            }
        }
    }
}

private class Licence(val id: String, val name: String, val kind: String, val text: String)

@Composable
internal fun LicenceScreen(files: List<VehicleFile>, back: () -> Unit) {
    val context = LocalContext.current
    val texts by produceState(emptyList<Licence>()) {
        value = withContext(Dispatchers.IO) {
            fun text(file: String) = context.assets.open("licenses/$file.txt").bufferedReader().use { it.readText() }
            listOf(Licence("font", "Barlow", "Font · SIL Open Font License 1.1", text("barlow")), Licence("icons", "Lucide", "Icons · ISC License", text("lucide")))
        }
    }
    // Only the short name in the closed row. The address of the licence follows the comma.
    val all = files.map { Licence("vehicle:${it.id}", it.name, "Vehicle file · ${it.licence.substringBefore(',')}", "${it.source}\n\n${it.licence}") } + texts
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    CardPage("Licences", back) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(all, key = { it.id }) { licence ->
                val open = licence.id == shown
                VisitOptions(licence.name, licence.kind, open, { shown = if (open) null else licence.id }) { Note(licence.text) }
            }
        }
    }
}

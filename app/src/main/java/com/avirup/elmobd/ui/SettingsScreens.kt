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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.avirup.elmobd.scanner.shareable
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsScreen(app: ScannerApp, back: () -> Unit, open: (Screen) -> Unit) {
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    CardPage("Settings", back) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            CardTitle("Connection", above = 6.dp)
            PlainCard {
                CardLink("Adapter", chosen?.let { it.name ?: "Without a name" } ?: "None chosen", R.drawable.ic_cable) { open(Screen.Adapter) }
                CardDivider()
                CardLink("Connection log", "What was said over the last connection", R.drawable.ic_activity) { open(Screen.Log) }
                CardDivider()
                CardLink("Adapter check", "Ends the connection, then tests the adapter", R.drawable.ic_scan_line) { open(Screen.Check) }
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
    CardPage("Connection log", back, action = { TextButton({ events = log.all() }) { Text("Refresh") } }) {
        Note("Newest first. The log is gone when the app closes or connects again.", Modifier.padding(start = 4.dp, end = 4.dp, bottom = 10.dp))
        if (events.isEmpty()) {
            PlainCard { Note("Nothing yet.", Modifier.padding(16.dp)) }
            return@CardPage
        }
        // The card keeps its place, and the lines move inside it.
        Surface(Modifier.fillMaxWidth().weight(1f), shape = MaterialTheme.shapes.large, color = colors.surface) {
            LazyColumn(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(events.asReversed()) {
                    Text(it.line(), style = small, color = when (it.kind) {
                        WireEvent.Kind.Sent -> colors.primary
                        WireEvent.Kind.Received -> colors.onSurface
                        else -> colors.onSurfaceVariant
                    })
                }
            }
        }
        Note("The shared file leaves out the VIN and the Bluetooth address. This page can show the VIN.", Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp))
        FooterAction("Share log") {
            val snapshot = events
            scope.launch {
                val text = withContext(Dispatchers.Default) { report(snapshot) }
                share("connection-log.txt", text)
            }
        }
    }
}

// The adapter's address and the saved car are never part of it.
private fun report(events: List<WireEvent>) = buildString {
    appendLine("Connection log · $version")
    appendLine("Phone ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
    appendLine("Milliseconds since the app started")
    for (line in shareable(events)) appendLine(line)
}

private class Licence(val name: String, val kind: String, val text: String)

@Composable
internal fun LicenceScreen(files: List<VehicleFile>, back: () -> Unit) {
    val context = LocalContext.current
    val texts by produceState(emptyList<Licence>()) {
        value = withContext(Dispatchers.IO) {
            fun text(file: String) = context.assets.open("licenses/$file.txt").bufferedReader().use { it.readText() }
            listOf(Licence("Barlow", "Font · SIL Open Font License 1.1", text("barlow")), Licence("Lucide", "Icons · ISC License", text("lucide")))
        }
    }
    // Only the short name in the closed row. The address of the licence follows the comma.
    val all = files.map { Licence(it.name, "Vehicle file · ${it.licence.substringBefore(',')}", "${it.source}\n\n${it.licence}") } + texts
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    CardPage("Licences", back) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(all) { licence ->
                val open = licence.name == shown
                VisitOptions(licence.name, licence.kind, open, { shown = if (open) null else licence.name }) { Note(licence.text) }
            }
        }
    }
}

package com.avirup.elmobd.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.BuildConfig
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
    Page("Settings", back) {
        item { LinkRow("Adapter", chosen?.let { it.name ?: "Without a name" } ?: "None chosen") { open(Screen.Adapter) } }
        item { LinkRow("Connection log", "What was said over the last connection") { open(Screen.Log) } }
        item { LinkRow("Adapter check", "Tests the adapter and ends the connection first") { open(Screen.Check) } }
        item { LinkRow("Licences", "Font, icons and vehicle files") { open(Screen.Licences) } }
        item { Note("ELM OBD 2 · $version", Modifier.padding(top = 16.dp)) }
    }
}

private val version = "${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE} · ${BuildConfig.COMMIT}"

@Composable
internal fun LogScreen(log: ConnectionLog, back: () -> Unit, share: (String, String) -> Unit) {
    var events by remember { mutableStateOf(log.all()) }
    val scope = rememberCoroutineScope()
    val small = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
    Page("Connection log", back) {
        item {
            Note("The newest line comes first. The log is gone when the app closes or connects again.", Modifier.padding(top = 16.dp))
            Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (events.isNotEmpty()) Action("Share") {
                    val snapshot = events
                    scope.launch {
                        val text = withContext(Dispatchers.Default) { report(snapshot) }
                        share("connection-log.txt", text)
                    }
                }
                Action("Refresh", secondary = true) { events = log.all() }
            }
            Note("The shared file leaves out the VIN and the Bluetooth address. On this screen the VIN stays visible.", Modifier.padding(bottom = 10.dp))
        }
        if (events.isEmpty()) item { Note("Nothing yet.") }
        items(events.asReversed()) { Text(it.line(), style = small) }
    }
}

// The adapter's address and the saved car are never part of it.
private fun report(events: List<WireEvent>) = buildString {
    appendLine("Connection log · $version")
    appendLine("Phone ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
    appendLine("Milliseconds since the app started")
    for (line in shareable(events)) appendLine(line)
}

@Composable
internal fun LicenceScreen(files: List<VehicleFile>, back: () -> Unit) {
    val context = LocalContext.current
    val texts by produceState(emptyList<Pair<String, String>>()) {
        value = withContext(Dispatchers.IO) {
            listOf("Barlow font" to "barlow", "Lucide icons" to "lucide").map { (name, file) ->
                name to context.assets.open("licenses/$file.txt").bufferedReader().use { it.readText() }
            }
        }
    }
    Page("Licences", back) {
        items(files) { file ->
            Section(file.name)
            Note("${file.source}\n${file.licence}")
        }
        items(texts) { (name, text) ->
            Section(name)
            Note(text)
        }
    }
}

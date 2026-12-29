package com.avirup.elmobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.Driven
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.diagnostics.driven
import com.avirup.elmobd.diagnostics.headline
import com.avirup.elmobd.diagnostics.report
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.before
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The latest scan of the connected car, or of any car when none is recognised.
internal fun latest(scans: List<DiagnosticScan>?, car: String?): DiagnosticScan? =
    if (car == null) scans?.firstOrNull() else scans?.firstOrNull { it.carId == car }

@Composable
internal fun trips(app: ScannerApp, car: String?, from: Long?, to: Long): Driven? {
    val result by produceState<Driven?>(null, car, from, to) {
        // The answer for another scan must not stay.
        value = null
        if (from != null) value = withContext(Dispatchers.IO) { driven(app.history, car, from, to) }
    }
    return result
}

// One page for the latest scan and for older ones. Opening it asks the car nothing.
@Composable
internal fun DiagnosticsScreen(app: ScannerApp, back: () -> Unit, share: (String, String) -> Unit) {
    val state by app.scanner.diagnostics.state.collectAsStateWithLifecycle()
    val scans by app.scanner.diagnostics.scans.collectAsStateWithLifecycle()
    val car by app.scanner.currentCar.collectAsStateWithLifecycle()
    var history by rememberSaveable { mutableStateOf(false) }
    // The scan opened from the history, and the part of it that is open. See ScanPart.
    var older by rememberSaveable { mutableStateOf<String?>(null) }
    var part by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }

    val opened = older?.let { id -> scans?.find { it.id == id } }
    val scan = opened ?: state.scan ?: latest(scans, car)
    val before = remember(scan, scans) { if (scan?.end == null) null else scans?.before(scan) }
    val driven = trips(app, scan?.carId, before?.at, scan?.at ?: 0)
    val up: () -> Unit = {
        if (part.isNotEmpty()) part = "" else if (older != null) older = null else if (history) history = false else back()
    }
    BackHandler(history || part.isNotEmpty()) { up() }
    // Turning the screen off ends the connection, and with it the scan.
    if (state.running) KeepScreenOn()
    val send = { if (scan != null) share("diagnostic-report.txt", report(scan, before, driven)) }

    when {
        part.isNotEmpty() && scan != null -> ScanPart(scan, part, up, send) { deleting = true }
        history && opened == null -> Page("Scan history", up) {
            val all = scans.orEmpty()
            if (all.isEmpty()) item { Note(if (scans == null) "Reading…" else "No scans yet.", Modifier.padding(top = 16.dp)) }
            items(all, key = { it.id }) { LinkRow("${dayAndTime(it.at)} · ${it.name}", headline(it)) { older = it.id } }
        }
        else -> Page("Diagnostics", up, action = {
            if (opened != null) TextButton(send) { Text("Share") }
            else if (!scans.isNullOrEmpty()) TextButton({ history = true }) { Text("History") }
        }) {
            if (scan != null) scanContent(scan, before, driven) { part = it }
            if (opened == null) item { ScanControls(app, state, scan) }
        }
    }
    if (deleting && scan?.end != null) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete this scan?") },
        text = { Text("${dayAndTime(scan.at)} · ${scan.name}") },
        confirmButton = {
            TextButton({
                deleting = false
                part = ""
                older = null
                app.scanner.diagnostics.delete(scan.id)
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
}

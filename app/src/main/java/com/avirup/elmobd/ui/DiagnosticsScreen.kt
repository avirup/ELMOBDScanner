package com.avirup.elmobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.key
import com.avirup.elmobd.R
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.diagnostics.day
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.Driven
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.diagnostics.driven
import com.avirup.elmobd.diagnostics.headline
import com.avirup.elmobd.diagnostics.report
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.before
import java.time.ZoneId

// Never the scan of another saved car. One without a car can come from before this car was saved.
internal fun latest(scans: List<DiagnosticScan>?, car: String?): DiagnosticScan? =
    scans?.firstOrNull { car == null || it.carId == null || it.carId == car }

@Composable
internal fun trips(app: ScannerApp, car: String?, from: Long?, to: Long): Driven? {
    if (car == null || from == null || to < from) return null
    return historyValue(car, from, to) { driven(app.history, car, from, to) }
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
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val historyList = rememberLazyListState()

    val opened = older?.let { id -> scans?.find { it.id == id } }
    val scan = if (history) opened else state.scan ?: latest(scans, car)
    val summaryList = key(scan?.id, history) { rememberLazyListState() }
    val inDetail = part.isNotEmpty() && scan != null && detailId == scan.id
    val before = remember(scan, scans) { if (scan?.end == null) null else scans?.before(scan) }
    val driven = trips(app, scan?.carId, before?.at, scan?.at ?: 0)
    val up: () -> Unit = {
        if (inDetail) part = "" else if (older != null) older = null else if (history) history = false else back()
    }
    BackHandler(history || inDetail) { up() }
    // Turning the screen off ends the connection, and with it the scan.
    if (state.running) KeepScreenOn()
    val send = { if (scan != null) share("diagnostic-report.txt", report(scan, before, driven)) }

    when {
        inDetail -> ScanPart(scan, part, up, send) { deleting = scan.id }
        history && opened == null -> CardPage("Scan history", up) {
            val zone = ZoneId.systemDefault()
            val groups = remember(scans, zone, phoneFormats) { scans.orEmpty().groupBy { day(it.at, zone) } }
            LazyColumn(Modifier.weight(1f), historyList, contentPadding = PaddingValues(bottom = Layout.inset)) {
                if (groups.isEmpty()) item { Note(if (scans == null) "Reading…" else "No scans yet.") }
                for ((date, entries) in groups) {
                    item { CardTitle(date) }
                    itemsIndexed(entries, key = { _, item -> item.id }) { index, item ->
                        ListCard(index, entries.size, { older = item.id }) {
                            Text(headline(item), style = MaterialTheme.typography.titleMedium)
                            Note("${item.name} · ${phoneFormats.time(item.at, zone)}")
                        }
                    }
                }
            }
        }
        else -> CardPage("Diagnostics", up, action = {
            if (opened != null) TextButton(send) { Text("Share") }
            else if (!scans.isNullOrEmpty()) TextButton({ history = true }) { Text("History") }
        }, footer = {
            if (opened == null) ScanControls(app, state, scan)
        }) {
            LazyColumn(Modifier.weight(1f), summaryList, contentPadding = PaddingValues(bottom = Layout.inset)) {
                if (scan != null) scanContent(scan, before, driven) {
                    detailId = scan.id
                    part = it
                } else if (scans == null) item { Note("Reading saved scans…") }
                else item {
                    VisitHint(R.drawable.ic_scan_line, "No scan yet",
                        "Scan for fault codes, the warning light and emission checks. Scanning does not clear codes.")
                }
            }
        }
    }
    if (deleting != null && deleting == scan?.id && scan?.end != null && inDetail) {
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this scan?") },
            text = { Text("${dayAndTime(scan.at)} · ${scan.name}\nThis removes the saved report from this phone.") },
            confirmButton = {
                TextButton({
                    deleting = null
                    part = ""
                    older = null
                    app.scanner.diagnostics.delete(scan.id)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }
}

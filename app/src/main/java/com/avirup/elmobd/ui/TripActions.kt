package com.avirup.elmobd.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.Journey
import com.avirup.elmobd.recording.TripFuel
import com.avirup.elmobd.vehicles.FuelModel
import kotlinx.serialization.json.Json

internal enum class TripExport(val label: String) {
    Readings("CSV · All readings"), Archive("ZIP · Readings and trip summary"), Fuel("CSV · Fuel readings")
}

internal fun tripExports(model: FuelModel?, totals: TripFuel?) = TripExport.entries.filter {
    it != TripExport.Fuel || model != null && (totals?.estimated?.covered ?: 0L) > 0
}

@Composable
internal fun TripMenu(trip: Journey, note: () -> Unit, editable: Boolean, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ menu = true }) { Picture(R.drawable.ic_more, "Trip options") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Private note") }, { menu = false; note() })
            DropdownMenuItem({ Text("Delete trip", color = MaterialTheme.colorScheme.error) },
                { menu = false; confirming = true }, enabled = editable)
        }
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text("Delete this trip?") },
        text = { Column {
            TripTime(trip)
            Text("All readings and private notes for this trip will be permanently deleted.", Modifier.padding(top = 12.dp))
        } },
        confirmButton = { TextButton({ confirming = false; delete() }, enabled = editable) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripActions(app: ScannerApp, trip: Journey, model: FuelModel?, fuel: Result<TripFuel>?,
                         exporting: Boolean, closeExport: () -> Unit,
                         editing: Boolean, closeNote: () -> Unit, editable: Boolean, edit: (String?) -> Unit) {
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val csv = rememberLauncherForActivityResult(CreateDocument("text/csv")) {
        if (it != null) app.tripFiles.save(it, trip, false)
    }
    val zip = rememberLauncherForActivityResult(CreateDocument("application/zip")) {
        if (it != null) app.tripFiles.save(it, trip, true)
    }
    // Keep the chosen settings while Android owns the document picker, including across rotation.
    var pending by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }
    val fuelCsv = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        val settings = pending
        pending = null
        if (uri != null && settings != null) {
            app.tripFiles.saveFuel(uri, trip, Json.decodeFromString(FuelModel.serializer(), settings))
        }
    }
    if (exporting) {
        val choices = tripExports(model, fuel?.getOrNull())
        var selected by rememberSaveable { mutableStateOf(TripExport.Readings) }
        ModalBottomSheet(onDismissRequest = closeExport, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Text("Export trip", style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.selectableGroup().padding(vertical = 12.dp)) {
                    for (choice in choices) CardChoice(choice.label, null, selected == choice) { selected = choice }
                }
                if (model != null && fuel == null) Note("Checking fuel coverage…")
                if (fuel?.isFailure == true) Note("Could not read fuel data.")
                Note("Car details and private notes stay on your phone.", Modifier.padding(vertical = 8.dp))
                FooterAction("Save file", R.drawable.ic_download, enabled = !busy && selected in choices) {
                    closeExport()
                    when (selected) {
                        TripExport.Readings -> csv.launch("readings.csv")
                        TripExport.Archive -> zip.launch("trip.zip")
                        TripExport.Fuel -> {
                            pending = Json.encodeToString(FuelModel.serializer(), checkNotNull(model))
                            fuelCsv.launch("fuel.csv")
                        }
                    }
                }
            }
        }
    }
    if (editing) {
        var note by rememberSaveable(trip.id, trip.note) { mutableStateOf(trip.note) }
        AlertDialog(onDismissRequest = closeNote, title = { Text("Private note") }, text = {
            Column {
                OutlinedTextField(note, { if (it.length <= 4000) note = it }, Modifier.fillMaxWidth(),
                    readOnly = !editable, minLines = 3, maxLines = 6)
                if (!editable) Note("Finish recording or saving before changing a trip.")
            }
        }, confirmButton = {
            TextButton({ edit(note); closeNote() }, enabled = editable && note != trip.note) { Text("Save note") }
        }, dismissButton = { TextButton(closeNote) { Text("Cancel") } })
    }
}

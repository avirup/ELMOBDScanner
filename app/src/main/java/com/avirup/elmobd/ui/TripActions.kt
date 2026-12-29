package com.avirup.elmobd.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.Journey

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
internal fun TripActions(app: ScannerApp, trip: Journey, exporting: Boolean, closeExport: () -> Unit,
                         editing: Boolean, closeNote: () -> Unit, editable: Boolean, edit: (String?) -> Unit) {
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val csv = rememberLauncherForActivityResult(CreateDocument("text/csv")) {
        if (it != null) app.tripFiles.save(it, trip, false)
    }
    val zip = rememberLauncherForActivityResult(CreateDocument("application/zip")) {
        if (it != null) app.tripFiles.save(it, trip, true)
    }
    if (exporting) {
        var archive by rememberSaveable { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = closeExport, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Text("Export trip", style = MaterialTheme.typography.headlineSmall)
                Note("All recorded readings and elapsed times are included.", Modifier.padding(vertical = 12.dp))
                for (compressed in listOf(false, true)) {
                    Row(Modifier.fillMaxWidth().selectable(archive == compressed, role = Role.RadioButton,
                        onClick = { archive = compressed }).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(archive == compressed, onClick = null)
                        Text(if (compressed) "ZIP · Readings and trip summary" else "CSV · All readings", Modifier.padding(start = 12.dp))
                    }
                }
                Note("Car details and private notes stay on your phone.", Modifier.padding(vertical = 8.dp))
                FooterAction("Save file", R.drawable.ic_download, enabled = !busy) {
                    closeExport()
                    if (archive) zip.launch("trip.zip") else csv.launch("readings.csv")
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

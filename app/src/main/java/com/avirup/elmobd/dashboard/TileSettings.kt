package com.avirup.elmobd.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.ui.LinkRow
import com.avirup.elmobd.ui.Note

// Something a tile can show. "note" tells two ECUs apart, or gives the unit.
internal data class Choice(val key: ValueKey, val name: String, val note: String?, val numeric: Boolean)

// What this car offers. The main ECU is meant whenever it is known, so the tile also fits the next car.
internal fun offered(values: List<Pair<String, Measurement>>, main: String?): List<Choice> =
    listOf(gear) + values.filter { (_, value) -> value.id != GEAR }.distinctBy { (ecu, value) -> ecu to value.id }.sortedBy { (ecu) -> ecu != main }
        .map { (ecu, value) -> choice(value, ecu.takeIf { it != main }) }

// Everything the standard has, for a car that is not here now.
internal fun standardChoices(): List<Choice> =
    listOf(gear) + MeasurementCatalogue.standard.layouts.values.flatMap { it.fields }.map { choice(it, null) }

// Always offered, because the app can calculate it.
private val gear = Choice(ValueKey(null, GEAR), "Gear", "From the ECU, or calculated", numeric = false)

private fun choice(measurement: Measurement, ecu: String?) = Choice(ValueKey(ecu, measurement.id), measurement.name,
    listOfNotNull(measurement.unit, ecu?.let { "ECU $it" }).joinToString(" · ").ifEmpty { null }, measurement.unit != null)

private val tints = listOf("Colour of the style") + DashStyle.entries.map { "Colour of ${it.title}" }

// "use" receives null to remove the tile.
@Composable
internal fun TileSettings(scanner: ScannerRepository, tile: Tile, removable: Boolean, close: () -> Unit, use: (Tile?) -> Unit) {
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf(tile) }
    var picking by remember { mutableStateOf(false) }
    var limits by remember { mutableStateOf(false) }
    val here = remember(capabilities, main) { offered(capabilities.map { it.ecu to it.measurement }, (main as? MainEcu.Found)?.ecu) }
    val standard = remember { standardChoices() }
    val chosen = (here + standard).find { it.key == draft.key }

    AlertDialog(onDismissRequest = close, title = { Text("Tile") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LinkRow("Reading", chosen?.name ?: shortLabel(draft.id, null)) { picking = true }
            if (chosen?.numeric != false) Pick("Drawn as", draft.face.title, Face.entries.map { it.title }) { draft = draft.copy(face = Face.entries[it]) }
            Pick("Colour", tints[draft.tint], tints) { draft = draft.copy(tint = it) }
            if (chosen?.numeric == true && capabilities.isNotEmpty())
                LinkRow("Limits for this car", "Scale and red zone, on every tile that shows this reading") { limits = true }
            if (removable) TextButton({ use(null) }) { Text("Remove tile", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton({ use(draft) }) { Text("Apply") } }, dismissButton = { TextButton(close) { Text("Cancel") } })
    if (picking) ReadingPicker(here, standard, connected = capabilities.isNotEmpty(), close = { picking = false }) {
        draft = draft.copy(id = it.key.id, ecu = it.key.ecu, face = if (it.numeric) draft.face else Face.Number)
        picking = false
    }
    if (limits) LimitsDialog(scanner, draft.id) { limits = false }
}

@Composable
private fun Pick(label: String, now: String, options: List<String>, choose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        LinkRow(label, now) { open = true }
        DropdownMenu(open, { open = false }) {
            for ((i, option) in options.withIndex()) DropdownMenuItem({ Text(option) }, {
                choose(i)
                open = false
            })
        }
    }
}

@Composable
private fun ReadingPicker(here: List<Choice>, standard: List<Choice>, connected: Boolean, close: () -> Unit, choose: (Choice) -> Unit) {
    var query by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(!connected) }
    val choices = if (all) (here + standard).distinctBy { it.key } else here
    val matches = choices.filter { choice -> query.trim().let { choice.name.contains(it, true) || choice.note.orEmpty().contains(it, true) } }
    AlertDialog(onDismissRequest = close, confirmButton = { TextButton(close) { Text("Close") } }, text = {
        Column {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search") })
            if (connected) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(all, role = Role.Switch) { all = it }, verticalAlignment = Alignment.CenterVertically) {
                Note("Also readings that this car does not offer", Modifier.weight(1f).padding(end = 8.dp))
                Switch(all, null)
            }
            if (matches.isEmpty()) Note("Nothing found", Modifier.padding(vertical = 16.dp))
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(matches) { choice -> LinkRow(choice.name, choice.note) { choose(choice) } }
            }
        }
    })
}

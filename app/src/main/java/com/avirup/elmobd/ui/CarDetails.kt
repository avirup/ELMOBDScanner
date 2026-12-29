package com.avirup.elmobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.engine.CarIdentity
import com.avirup.elmobd.engine.GearSource
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.engineSerial
import com.avirup.elmobd.engine.gearSources
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.VehicleFile
import java.time.LocalDate

@Composable
internal fun CarDetails(scanner: ScannerRepository, car: GarageCar, back: () -> Unit, edit: () -> Unit) =
    CardPage("Car details", back, action = {
        IconButton(edit) { Picture(R.drawable.ic_pencil, "Edit car", 22, MaterialTheme.colorScheme.primary) }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            GlowCard {
                Text(car.name, style = MaterialTheme.typography.titleLarge)
                Note(car.statusText)
                CarPicture(Modifier.padding(vertical = 14.dp))
                VisitPair { slot ->
                    Column(slot) {
                        Note("Registration")
                        Text(car.garage.registration.ifBlank { "Not added" }, style = MaterialTheme.typography.titleSmall)
                    }
                    Column(slot) {
                        Note("Odometer")
                        Text(car.garage.reading?.text(LocalDate.now()) ?: "Not entered", style = MaterialTheme.typography.titleSmall.digits)
                    }
                }
            }
            if (car.status == CarStatus.Connected) ConnectedIdentity(scanner, car.record) else SavedIdentity(car.record)
        }
    }

@Composable
private fun Identity(rows: List<Pair<String, String>>, right: String? = null) {
    CardTitle("Identity and ECUs")
    PlainCard {
        right?.let { Note(it, Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp)) }
        rows.forEachIndexed { index, (name, value) ->
            if (index > 0) CardDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                Text(value, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.titleSmall.digits)
            }
        }
    }
}

// What the car said when it was last connected.
@Composable
internal fun SavedIdentity(car: CarRecord) {
    val main = car.mainEcu ?: car.engineSerial?.ecu ?: car.facts.ecus.keys.singleOrNull()
    Identity(buildList {
        add("VIN" to (car.vin ?: "Unavailable"))
        add("Engine ECU serial" to (car.engineSerial?.value ?: "Unavailable"))
        for ((ecu, saved) in car.facts.ecus.toSortedMap())
            add((if (ecu == main) "Main ECU $ecu" else "ECU $ecu") to (saved.calibrations?.value?.joinToString() ?: "Software not known"))
        car.facts.protocol?.let { add("Protocol" to protocolName(it.value)) }
    }, car.lastSeen?.let { "Saved ${dayAndTime(it).replaceFirstChar(Char::lowercase)}" })
}

@Composable
private fun ConnectedIdentity(scanner: ScannerRepository, record: CarRecord) {
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val identity by scanner.identity.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val tuning by scanner.tuning.collectAsStateWithLifecycle()
    val engine = (main as? MainEcu.Found)?.ecu
    val gear = gearSources(capabilities, tuning, selected?.file)
    Identity(buildList {
        add("VIN" to when (val now = identity) {
            is CarIdentity.Known -> now.vin
            CarIdentity.BySerial, CarIdentity.Provisional -> record.vin?.let { "$it (saved)" } ?: "Unavailable"
            CarIdentity.Unknown -> "Not read yet"
        })
        if (found.identity.complete) add("Engine ECU serial" to
            (found.engineSerial(engine)?.value ?: record.engineSerial?.let { "${it.value} (saved)" } ?: "Unavailable"))
        for (ecu in found.ecus.sorted()) add((if (ecu == engine) "Main ECU $ecu" else "ECU $ecu") to
            (found.identity.calibrationsByEcu[ecu]?.joinToString() ?: "Software not known"))
        (found.protocol as? Evidence.Known)?.let { add("Protocol" to protocolName(it.value)) }
        add("Gear" to words(gear))
    })
    if (identity == CarIdentity.BySerial) Note("Recognised by the engine ECU serial.", Modifier.padding(start = 4.dp, top = 8.dp))
    if (GearSource.Learned in gear || tuning.progress != null)
        Action("Learn the gears again", Modifier.padding(top = 12.dp), secondary = true) { scanner.forgetGearing() }
    MainEcuQuestion(scanner)
}

private fun words(gear: List<GearSource>) = gear.joinToString(", otherwise ") {
    when (it) {
        GearSource.Ecu -> "from the ECU"
        GearSource.File -> "calculated with the vehicle file"
        GearSource.Learned -> "calculated with learned gears"
    }
}.ifEmpty { "not known" }.replaceFirstChar { it.uppercase() }

// No choice leaves automatic detection alone. An explicit null file declines the match.
internal class FileEdit(val file: VehicleFile?)

@Composable
internal fun EditCarForm(car: GarageCar, files: List<VehicleFile>, automatic: Boolean, back: () -> Unit,
                         save: (Garage, String, FileEdit?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(car.record.name.orEmpty()) }
    var registration by rememberSaveable { mutableStateOf(car.garage.registration) }
    var km by rememberSaveable { mutableStateOf(car.garage.currentKm?.toString().orEmpty()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var changed by rememberSaveable { mutableStateOf(false) }
    var fileId by rememberSaveable { mutableStateOf<String?>(null) }
    val file = if (changed) files.find { it.id == fileId } else car.file
    if (picking) {
        BackHandler { picking = false }
        FileScreen(files, file, { picking = false }) { fileId = it?.id; changed = true }
        return
    }
    val check = OdometerCheck(car.garage, registration, km, LocalDate.now())
    val missing = changed && fileId != null && file == null
    FormPage("Edit car", null, back, "Save changes", check.saved?.takeUnless { missing }?.let { next ->
        { save(next, name.trim(), if (changed) FileEdit(file) else null) }
    }) {
        Field("Name", name, hint = "Leave blank to use the vehicle file name.", longest = 40) { name = it }
        Field("Registration", registration, longest = 20) { registration = it }
        Field("Odometer", km, unit = "km", keyboard = KeyboardType.Number, error = check.error, longest = 7,
            hint = "Counts any higher fill-up or service reading too.") { km = it }
        CardTitle("Vehicle file", above = 6.dp)
        PlainCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(file?.name ?: if (missing) "File unavailable" else "None in use", style = MaterialTheme.typography.titleMedium)
                Note(when {
                    missing -> "Choose a file again before saving."
                    file == null -> "Standard readings work without a vehicle file."
                    changed || !automatic -> "Chosen by you"
                    else -> "Selected automatically"
                })
                if (file != null && automatic && !changed && car.status == CarStatus.Connected) {
                    Action("Confirm this file", Modifier.fillMaxWidth()) { fileId = file.id; changed = true }
                }
                Action("Change vehicle file", Modifier.fillMaxWidth(), secondary = true) { picking = true }
            }
        }
    }
}

@Composable
internal fun FileScreen(files: List<VehicleFile>, chosen: VehicleFile?, back: () -> Unit, choose: (VehicleFile?) -> Unit) = CardPage("Vehicle file", back) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp), Arrangement.spacedBy(12.dp)) {
        Note("It adds readings that only this model has.")
        PlainCard {
            for (file in files) {
                Choice(file.name, null, chosen?.id == file.id) { choose(file); back() }
                CardDivider()
            }
            Choice("None of these", "Standard readings still work", chosen == null) { choose(null); back() }
        }
    }
}

@Composable
private fun Choice(label: String, note: String?, chosen: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(chosen, onClick = null)
        Column(Modifier.padding(start = 14.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            note?.let { Note(it) }
        }
    }

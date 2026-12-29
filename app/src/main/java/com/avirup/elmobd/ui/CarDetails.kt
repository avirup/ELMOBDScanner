package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextAlign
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
internal fun CarDetails(scanner: ScannerRepository, car: GarageCar, back: () -> Unit, open: (GarageView, Int) -> Unit) {
    val connected = car.status == CarStatus.Connected
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    DetailsPage(car, automatic = if (connected) selected?.byApp == true else car.record.file == null, back, open, { scanner.renameCar(car.record.id, it) },
        // Choosing the automatic selection confirms it. Only the connected car can tell whether it fits.
        confirm = if (connected) selected?.takeIf { it.byApp }?.let { { scanner.choose(it.file) } } else null) {
        if (connected) ConnectedIdentity(scanner, car.record) else SavedIdentity(car.record)
    }
}

@Composable
internal fun DetailsPage(car: GarageCar, automatic: Boolean, back: () -> Unit, open: (GarageView, Int) -> Unit, rename: (String) -> Unit,
                         confirm: (() -> Unit)?, identity: @Composable () -> Unit) = CardPage("Car details", back, car.name) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
        PlainCard {
            CardLink("Name", car.name, R.drawable.ic_car_front) { renaming = true }
            CardDivider()
            CardLink("Registration", car.garage.registration.ifBlank { "Not added" }, R.drawable.ic_pencil) { open(GarageView.Odometer, -1) }
            CardDivider()
            CardLink("Odometer", car.garage.reading?.text(LocalDate.now()) ?: "Not entered", R.drawable.ic_gauge) { open(GarageView.Odometer, -1) }
        }
        CardTitle("Vehicle file")
        PlainCard {
            // The question needs two buttons. Otherwise the row itself is the way to change.
            if (confirm == null) CardLink(car.file?.name ?: "None in use", if (car.file == null) "Standard readings work without one."
                else if (automatic) "Selected automatically. Tap to change." else "Chosen by you. Tap to change.", R.drawable.ic_file) { open(GarageView.File, -1) }
            else {
                Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Picture(R.drawable.ic_file, null, 22, MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(car.file?.name.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        Note("Selected automatically. Correct?")
                    }
                }
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
                    Action("Yes, correct", Modifier.weight(1f), onClick = confirm)
                    Action("Change", Modifier.weight(1f), secondary = true) { open(GarageView.File, -1) }
                }
            }
        }
        identity()
    }
    if (renaming) RenameCar(car.record.name.orEmpty(), { renaming = false }, rename)
}

@Composable
private fun Identity(rows: List<Pair<String, String>>, right: String? = null) {
    CardTitle("Identity and ECUs", right)
    PlainCard {
        rows.forEachIndexed { index, (name, value) ->
            if (index > 0) CardDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Text(value, Modifier.weight(1.25f), textAlign = TextAlign.End, style = MaterialTheme.typography.titleSmall)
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

@Composable
internal fun OdometerForm(car: GarageCar, back: () -> Unit, save: (Garage) -> Unit) {
    var registration by rememberSaveable { mutableStateOf(car.garage.registration) }
    var km by rememberSaveable { mutableStateOf(car.garage.currentKm?.toString().orEmpty()) }
    val check = OdometerCheck(car.garage, registration, km, LocalDate.now())
    FormPage("Registration and odometer", car.name, back, "Save", check.saved?.let { { save(it) } }) {
        Field("Registration", registration, longest = 20) { registration = it }
        Field("Odometer", km, unit = "km", keyboard = KeyboardType.Number, error = check.error, longest = 7,
            hint = "Counts any higher fill-up or service reading too.") { km = it }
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

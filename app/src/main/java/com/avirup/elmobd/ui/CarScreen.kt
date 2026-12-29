package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.engine.CarIdentity
import com.avirup.elmobd.engine.IdentityReview
import com.avirup.elmobd.engine.engineSerial
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.GearSource
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.StorageProblem
import com.avirup.elmobd.engine.gearSources
import com.avirup.elmobd.vehicles.VehicleFile

// The connected car, and below it every saved one.
@Composable
internal fun CarScreen(app: com.avirup.elmobd.ScannerApp, files: List<VehicleFile>, back: () -> Unit, chooseFile: () -> Unit) {
    val scanner = app.scanner
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val problem by scanner.storageProblem.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val car = selected?.let { cars?.get(it) }
    if (car != null) {
        var trips by rememberSaveable(car.id) { mutableStateOf(false) }
        if (trips) {
            androidx.activity.compose.BackHandler { trips = false }
            HistoryScreen(app, { trips = false }, car.id)
            return
        }
        androidx.activity.compose.BackHandler { selected = null }
        val fileId = if (car.file != null) car.file?.id else car.noticeShownFor
        val vehicle = files.find { it.id == fileId }?.vehicle
        GaragePage(app, car, vehicle, carName(car, null, files), problem?.let { words(it) }, { trips = true }) { selected = null }
        return
    }
    Page("Garage", back) {
        problem?.let { item { Note(words(it), Modifier.padding(top = 16.dp)) } }
        item {
            Section("Connected car")
            if (connection.car is CarState.Answering) ConnectedCar(scanner, files, chooseFile) else Note("None.")
        }
        item { Section("Saved cars") }
        val saved = cars?.values?.sortedByDescending { it.lastSeen ?: 0 }
        if (saved.isNullOrEmpty()) item { Note(if (saved == null) "Reading…" else "None yet. A car is saved once it has given its VIN, or after you confirm it.") }
        else items(saved, key = { it.id }) { SavedCar(scanner, it, files) { selected = it.id } }
    }
}

private fun words(problem: StorageProblem) = when (problem) {
    StorageProblem.Damaged -> "A saved file could not be read. Its data is unavailable."
    StorageProblem.NotSaved -> "The last change could not be saved. The phone may be out of space. The app tries again at the next change."
}

private fun words(gear: List<GearSource>) = gear.joinToString(", otherwise ") {
    when (it) {
        GearSource.Ecu -> "from the ECU"
        GearSource.File -> "calculated with the vehicle file"
        GearSource.Learned -> "calculated with learned gears"
    }
}.ifEmpty { "not known" }.replaceFirstChar { it.uppercase() }

@Composable
private fun ConnectedCar(scanner: ScannerRepository, files: List<VehicleFile>, chooseFile: () -> Unit) {
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val identity by scanner.identity.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val tuning by scanner.tuning.collectAsStateWithLifecycle()
    val record = current?.let { cars?.get(it) }
    val engine = (main as? MainEcu.Found)?.ecu
    val serial = found.engineSerial(engine)
    val vin = (identity as? CarIdentity.Known)?.vin
    Column {
        InfoRow("Name", carName(record, selected?.file, files))
        InfoRow("VIN", when (val now = identity) {
            is CarIdentity.Known -> now.vin
            CarIdentity.BySerial, CarIdentity.Provisional -> record?.vin?.let { "$it (saved)" } ?: "Unavailable"
            CarIdentity.Unknown -> "Not read yet"
        })
        if (found.identity.complete) {
            InfoRow("Engine ECU serial", serial?.value ?: record?.engineSerial?.let { "${it.value} (saved)" } ?: "Unavailable")
            if (identity == CarIdentity.BySerial) Note("Recognised by the engine ECU serial.")
            if (cars != null && record == null) ConfirmCar(scanner, files, vin, serial?.value)
        }
        (found.protocol as? Evidence.Known)?.let { InfoRow("Protocol", protocolName(it.value)) }
        for (ecu in found.ecus.sorted()) {
            val software = found.identity.calibrationsByEcu[ecu]?.joinToString() ?: "Software not known"
            InfoRow(if (ecu == engine) "Main ECU $ecu" else "ECU $ecu", software)
        }
        val gear = gearSources(capabilities, tuning, selected?.file)
        InfoRow("Gear", words(gear))
        if (GearSource.Learned in gear || tuning.progress != null) Action("Learn the gears again", Modifier.padding(top = 8.dp), secondary = true) { scanner.forgetGearing() }
        MainEcuQuestion(scanner)

        Section("Vehicle file")
        val file = selected
        if (file == null) Note("None in use. Standard readings work without one.") else {
            Text(file.file.name, style = MaterialTheme.typography.titleMedium)
            Note(if (file.byApp) "Selected automatically" else "Chosen by you")
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (file?.byApp == true) Action("Correct") { scanner.choose(file.file) }
            Action("Change", secondary = true, onClick = chooseFile)
        }
    }
}

@Composable
private fun ConfirmCar(scanner: ScannerRepository, files: List<VehicleFile>, vin: String?, serial: String?) = Column {
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val review by scanner.identityReview.collectAsStateWithLifecycle()
    val suggested by scanner.suggestedCar.collectAsStateWithLifecycle()
    val saved = cars?.values.orEmpty()
    val owner = saved.singleOrNull { vin != null && it.vin == vin }
    val target = owner?.let { carName(it, null, files) } ?: "a new car"
    var failed by rememberSaveable(vin, serial, review) { mutableStateOf(false) }
    fun confirm(id: String?) { failed = !scanner.confirmCar(id, review) }
    Section("Confirm vehicle")
    when (review) {
        IdentityReview.Replacement -> {
            Note("The VIN matches $target. Confirm only if the engine ECU was replaced. The previous serial will be retired and the vehicle history kept.")
            Action("Confirm ECU replacement") { confirm(owner?.id) }
        }
        IdentityReview.Transfer -> {
            val other = saved.singleOrNull { it.engineSerial?.value == serial }
            val from = other?.let { carName(it, null, files) } ?: "another car"
            Note("This ECU belongs to $from. The VIN identifies $target. Transfer only if the ECU was moved. Each car keeps its own history.")
            Action("Transfer ECU to $target") { confirm(owner?.id) }
        }
        IdentityReview.Ambiguous -> Note("More than one saved car has this identifier. Check the saved cars before recording.")
        IdentityReview.Link -> {
            val candidate = saved.find { it.id == suggested }
            Note("This VIN is new. Does it belong to the car previously confirmed with this adapter?")
            if (candidate != null) Action("Link to ${carName(candidate, null, files)}") { confirm(candidate.id) }
            Action("Save separately", secondary = true) { confirm(null) }
        }
        null -> {
            Note(when {
                vin != null -> "This car is not saved."
                serial != null -> "No VIN. Confirm this ECU once to recognise the car by its serial."
                else -> "No usable VIN or ECU serial. Choose the car for this connection."
            })
            if (vin == null) for (car in saved.sortedByDescending { it.id == suggested }) {
                if (serial != null && car.engineSerial != null && car.engineSerial?.value != serial) continue
                val hint = if (car.id == suggested) " · Same adapter" else ""
                Action("This is ${carName(car, null, files)}$hint", Modifier.padding(top = 8.dp), secondary = true) { confirm(car.id) }
            }
            Action("Save as new car", Modifier.padding(top = 10.dp)) { confirm(null) }
        }
    }
    if (failed) Note("Could not confirm this car. Check the connection and saved identifiers.")
}

@Composable
internal fun FileScreen(scanner: ScannerRepository, files: List<VehicleFile>, back: () -> Unit) {
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    Page("Vehicle file", back) {
        item { Note("A vehicle file adds readings that only this model has.", Modifier.padding(vertical = 16.dp)) }
        items(files, key = { it.id }) { file ->
            Choice(file.name, selected?.file?.id == file.id) {
                scanner.choose(file)
                back()
            }
        }
        item {
            Choice("None of these", selected == null) {
                scanner.choose(null)
                back()
            }
        }
    }
}

@Composable
private fun Choice(label: String, chosen: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(chosen, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(chosen, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }

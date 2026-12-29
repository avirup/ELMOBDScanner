package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.engine.CarIdentity
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.engineSerial
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFile

// Only changes which car is looked at, never which one is connected. Hidden with a single car.
@Composable
internal fun CarMenu(cars: List<CarRecord>, files: List<VehicleFile>, connected: String?, unknown: Boolean, shown: String?, pick: (String?) -> Unit) {
    val count = cars.size + if (unknown) 1 else 0
    if (count < 2) return
    var open by rememberSaveable { mutableStateOf(false) }
    @Composable fun entry(name: String, note: String, on: Boolean, id: String?) = DropdownMenuItem({
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(name, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
            Note(note)
        }
    }, { open = false; pick(id) }, leadingIcon = { Picture(R.drawable.ic_car_front, null) },
        trailingIcon = { if (on) Picture(R.drawable.ic_check, "Shown", 20, MaterialTheme.colorScheme.primary) })
    Box {
        Surface({ open = true }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("$count cars", style = MaterialTheme.typography.bodyMedium)
                Picture(R.drawable.ic_chevron_down, "Choose which to show", 18, MaterialTheme.colorScheme.primary)
            }
        }
        DropdownMenu(open, { open = false }) {
            if (unknown) entry(UNKNOWN_CAR, "Connected", shown == null, null)
            for (car in cars) entry(carName(car, null, files), listOfNotNull(if (car.id == connected) "Connected" else seen(car.lastSeen),
                car.garage.currentKm?.let(::kmText)).joinToString(" · "), car.id == shown, car.id)
        }
    }
}

// "waiting" says what the app is doing, when it is not known yet whether there is a car.
@Composable
internal fun NoCar(waiting: String?, note: String?, back: () -> Unit) = CardPage("Garage", back) {
    note?.let { Note(it, Modifier.padding(bottom = 12.dp)) }
    GlowCard {
        CarPicture(Modifier.alpha(0.45f).padding(top = 14.dp, bottom = 20.dp))
        Text(waiting ?: "No car saved yet", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
        if (waiting == null) {
            Note("Connect to your car once and it appears here.", Modifier.fillMaxWidth().padding(top = 4.dp), TextAlign.Center)
            Action("Go to Home to connect", Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 52.dp), icon = R.drawable.ic_bluetooth, onClick = back)
        }
    }
}

// The connected car is none that the app knows.
@Composable
internal fun ConfirmCar(scanner: ScannerRepository, cars: List<CarRecord>, files: List<VehicleFile>, note: String?, menu: @Composable () -> Unit,
                        back: () -> Unit, chooseFile: () -> Unit) {
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val identity by scanner.identity.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val serial = found.engineSerial((main as? MainEcu.Found)?.ecu)?.value
    val vin = (identity as? CarIdentity.Known)?.vin
    var failed by rememberSaveable(vin, serial) { mutableStateOf(false) }
    // A car with a VIN, or with another serial, cannot be this one.
    val possible = if (vin != null) emptyList() else cars.filter { serial == null || it.engineSerial == null || it.engineSerial?.value == serial }
    CardPage("Garage", back, action = menu) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            note?.let { Note(it) }
            GlowCard {
                CarPicture(Modifier.padding(start = 32.dp, end = 32.dp, bottom = 14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Picture(R.drawable.ic_info, null, tint = MaterialTheme.colorScheme.tertiary)
                    Text(if (vin == null) "Which car is this?" else "Save this car?", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
                }
                Note(if (vin != null) "Its trips, fuel and services are then kept together."
                    else "It did not give a VIN. Choose once, and the app recognises it next time.", Modifier.padding(top = 8.dp, bottom = 4.dp))
                for (car in possible) Action(carName(car, null, files), Modifier.fillMaxWidth().padding(top = 8.dp), secondary = true) {
                    failed = !scanner.confirmCar(car.id)
                }
                Action("Save as a new car", Modifier.fillMaxWidth().padding(top = 8.dp), icon = R.drawable.ic_plus) { failed = !scanner.confirmCar(null) }
                if (failed) Note("Could not confirm this car. Check the connection and try again.", Modifier.padding(top = 8.dp))
            }
            PlainCard {
                CardLink("Vehicle file", selected?.let { "${it.file.name} · ${if (it.byApp) "Selected automatically" else "Chosen by you"}" } ?: "None in use",
                    R.drawable.ic_file, chooseFile)
            }
            MainEcuQuestion(scanner)
        }
    }
}

@Composable
internal fun RenameCar(before: String, close: () -> Unit, save: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(before) }
    AlertDialog(onDismissRequest = close, title = { Text("Rename car") },
        text = { Field("Name", name, hint = "Leave it empty to use the name of the vehicle file.", longest = 40) { name = it } },
        confirmButton = { TextButton({ save(name); close() }) { Text("Save") } }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
internal fun ForgetCar(name: String, close: () -> Unit, forget: () -> Unit) = AlertDialog(onDismissRequest = close, title = { Text("Forget $name?") },
    text = { Text("Its details, fuel and service logs and vehicle file choice are deleted from this phone. Recorded trips stay.") },
    confirmButton = { TextButton({ close(); forget() }) { Text("Forget", color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(close) { Text("Keep") } })

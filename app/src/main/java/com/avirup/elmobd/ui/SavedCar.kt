package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFile
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SavedCar(scanner: ScannerRepository, car: CarRecord, files: List<VehicleFile>, open: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    val name = carName(car, null, files)
    Column(Modifier.padding(vertical = 10.dp)) {
        LinkRow(name, "Details, fuel and service", open)
        Note(car.vin ?: "Without a VIN")
        car.engineSerial?.let { Note("Engine ECU · ${it.value}") }
        car.lastSeen?.let { Note("Last seen ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}") }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("Rename", secondary = true) { renaming = true }
            Action("Forget", secondary = true) { forgetting = true }
        }
    }
    HorizontalDivider()
    if (renaming) Rename(car.name.orEmpty(), { renaming = false }) { scanner.renameCar(car.id, it) }
    if (forgetting) AlertDialog(onDismissRequest = { forgetting = false },
        title = { Text("Forget $name?") },
        text = { Text("Its details, fuel and service logs, vehicle file and other choices are deleted from this phone. The app learns the rest again.") },
        confirmButton = {
            TextButton({
                forgetting = false
                scanner.forgetCar(car.id)
            }) { Text("Forget") }
        },
        dismissButton = { TextButton({ forgetting = false }) { Text("Keep") } })
}

@Composable
private fun Rename(before: String, close: () -> Unit, save: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(before) }
    AlertDialog(onDismissRequest = close, title = { Text("Name of this car") },
        text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, placeholder = { Text("Name of the vehicle file") }) },
        confirmButton = {
            TextButton({
                save(name)
                close()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

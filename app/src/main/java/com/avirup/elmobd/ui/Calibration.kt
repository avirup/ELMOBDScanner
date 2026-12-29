package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.*
import com.avirup.elmobd.vehicles.*

@Composable
internal fun Calibration(app: ScannerApp, car: CarRecord, tank: Tank, close: () -> Unit, save: (Garage) -> Unit) {
    val garage = car.garage
    val model = garage.model ?: return
    val start = garage.fills.singleOrNull { it.full && it.km == tank.end.km - tank.distance } ?: return
    val result = historyValue(car.id, start, tank, model) {
        runCatching {
            val trips = app.history.list().filter { it.car == car.id && it.date.take(10) in start.date..tank.end.date }
            trips.map { trip ->
                val total = app.history.fuel(trip, app.history.signals(trip), model.copy(correction = 1.0)).estimated
                CalibrationTrip(trip, total.km, total.litres, total.paired)
            }
        }
    }
    val rows = result?.getOrNull().orEmpty()
    var excluded by remember(rows) { mutableStateOf(emptySet<String>()) }
    val selected = rows.filter { it.trip.id !in excluded }
    val factor = tank.correctionFor(selected)
    AlertDialog(onDismissRequest = close, title = { Text("Calibrate from one tank") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Note("${start.date} to ${tank.end.date} · ${tank.distance} km · %.2f L".format(tank.litres))
            Note("Include every drive between the two fills. Exclude trips before or after them on those dates. Estimates use current settings at factor 1.")
            if (result == null) Note("Reading trips…")
            else if (result.isFailure) Note("Could not read trip data.")
            else if (rows.isEmpty()) Note("No trips found for this car on those dates.")
            for (row in rows) {
                val id = row.trip.id
                val included = id !in excluded
                LinkRow(row.trip.date, (if (included) "Included" else "Excluded") +
                    " · %.1f km · %.2f L".format(row.km, row.litres)) {
                    excluded = if (included) excluded + id else excluded - id
                }
            }
            if (factor != null) Note("Suggested correction ×%.4f. Apply only if the selected trips cover the whole tank.".format(factor))
            else if (rows.isNotEmpty()) Note("Requires completed trips without gaps, at least 95% paired coverage per trip and recorded distance within 5% of the odometer.")
        }
    }, confirmButton = {
        TextButton({ if (factor != null) save(garage.copy(model = model.copy(correction = factor))) },
            enabled = factor != null) { Text("Apply correction") }
    }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

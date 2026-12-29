package com.avirup.elmobd.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.avirup.elmobd.ScannerApp
import java.time.LocalDate
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.vehicles.*

internal enum class Edit { Details, Model, FillUp, Maintenance }

@Composable
internal fun GaragePage(app: ScannerApp, car: CarRecord, vehicle: VehicleDetails?, name: String, problem: String?, trips: () -> Unit, back: () -> Unit) {
    val garage = car.garage
    val tanks = remember(garage) { garage.tanks() }
    val current = garage.currentKm
    var editing by rememberSaveable(car.id) { mutableStateOf<Edit?>(null) }
    var index by rememberSaveable(car.id) { mutableIntStateOf(-1) }
    var failed by remember { mutableStateOf(false) }
    fun edit(kind: Edit, at: Int = -1) {
        index = at
        editing = kind
    }
    var fillsOpen by rememberSaveable { mutableStateOf(false) }
    var serviceOpen by rememberSaveable { mutableStateOf(false) }
    var calibration by rememberSaveable { mutableStateOf(false) }
    fun update(next: Garage) {
        failed = !app.scanner.updateGarage(car.id, garage, next)
        editing = null
        calibration = false
    }
    val today = LocalDate.now()
    val reminders = garage.reminders().sortedByDescending { it.due(current, today) }
    Page(name, back) {
        item {
            problem?.let { Note(it) }
            if (failed) Note("The car changed. Please try again.")
            LinkRow(garage.registration.ifBlank { "Vehicle details" },
                current?.let { "Latest odometer · $it km" } ?: "Add registration and odometer") { edit(Edit.Details) }
            Section("Fuel economy")
            if (tanks.isEmpty()) Note("Log two full tanks and every partial fill between them.")
            else {
                val distance = tanks.sumOf { it.distance }
                val litres = tanks.sumOf { it.litres }
                InfoRow("Full-tank average", "%.2f km/L".format(distance / litres))
                val last = tanks.last()
                InfoRow("Latest tank", "%.2f km/L".format(last.kmPerLitre) +
                    (last.cost?.let { " · %.2f/km".format(it / last.distance) } ?: ""))
                Note("$distance km · %.2f L".format(litres))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Add fill-up") { edit(Edit.FillUp) }
                Action("Add service", secondary = true) { edit(Edit.Maintenance) }
            }
            LinkRow("Trips and fuel analysis", "ECU fuel use and estimates", trips)
            if (reminders.isNotEmpty()) Section("Service reminders")
        }
        items(reminders) { entry ->
            val limits = listOfNotNull(entry.nextKm?.let { "$it km" }, entry.nextDate).joinToString(" or ")
            val status = if (entry.due(current, today)) "Due now" else "Next service"
            LinkRow(entry.work, "$status · $limits") { edit(Edit.Maintenance, garage.services.indexOf(entry)) }
        }
        item {
            LinkRow("Fuel history · ${garage.fills.size}", if (fillsOpen) "Hide" else "Show fill-ups") { fillsOpen = !fillsOpen }
        }
        if (fillsOpen) items(garage.fills.indices.sortedByDescending { garage.fills[it].km }) { i ->
            val fill = garage.fills[i]
            val tank = tanks.find { it.end == fill }
            val kind = if (fill.full) "Full" else "Partial"
            val details = listOfNotNull(fill.date, fill.fuel, fill.station,
                fill.cost?.let { "Paid %.2f".format(it) }, fill.pricePerLitre?.let { "%.2f/L".format(it) },
                tank?.let { "%.2f km/L".format(it.kmPerLitre) }, tank?.cost?.let { "%.2f/km".format(it / tank.distance) },
                fill.notes).filter { it.isNotBlank() }
            LinkRow("${fill.km} km · ${fill.litres} L · $kind", details.joinToString(" · ")) { edit(Edit.FillUp, i) }
        }
        item {
            LinkRow("Service history · ${garage.services.size}", if (serviceOpen) "Hide" else "Show records") { serviceOpen = !serviceOpen }
        }
        if (serviceOpen) items(garage.services.indices.sortedByDescending { garage.services[it].km }) { i ->
            val entry = garage.services[i]
            LinkRow(entry.work, "${entry.date} · ${entry.km} km" +
                (entry.cost?.let { " · Cost $it" } ?: "") +
                (entry.notes.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")) { edit(Edit.Maintenance, i) }
        }
        item {
            Section("Settings")
            LinkRow("Fuel estimate", garage.model?.let { "${it.displacementCc} cc · ×${it.correction}" }
                ?: "Off · Set up for live data and trips") { edit(Edit.Model) }
            if (garage.model != null && tanks.isNotEmpty()) {
                LinkRow("Check calibration", "Compare the latest tank with recorded trips") { calibration = true }
            }
        }
    }
    editing?.let { kind -> GarageEditor(garage, kind, index, vehicle, { editing = null }, ::update) }
    if (calibration && garage.model != null && tanks.isNotEmpty()) {
        Calibration(app, car, tanks.last(), { calibration = false }, ::update)
    }
}

package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.NextService
import com.avirup.elmobd.vehicles.nextService
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun GarageOverview(app: ScannerApp, car: GarageCar, note: String?, menu: @Composable () -> Unit, back: () -> Unit,
                            open: (GarageView, Int) -> Unit) {
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val trips = historyValue(car.record.id, trip.opened, trip.active) {
        if (trip.opened) runCatching { app.history.list().filter { it.car == car.record.id } }.getOrNull() else null
    }
    OverviewPage(car, trips?.let { list -> list.size to list.firstOrNull()?.started }, note, menu, back, open) {
        app.scanner.forgetCar(car.record.id)
        liveOrders(app).edit().remove(car.record.id).apply()
    }
}

// "trips" is their number and the start of the last one. Null until they were read.
@Composable
internal fun OverviewPage(car: GarageCar, trips: Pair<Int, Long?>?, note: String?, menu: @Composable () -> Unit, back: () -> Unit,
                          open: (GarageView, Int) -> Unit, forget: () -> Unit) =
    VehiclePage("Garage", back, menu, summary = {
        note?.let { Note(it, Modifier.padding(bottom = Layout.gap)) }
        CarCard(car, open, forget)
    }) { available ->
        GarageTiles(car, trips, available) { open(it, -1) }
    }

@Composable
private fun CarCard(car: GarageCar, open: (GarageView, Int) -> Unit, forget: () -> Unit) {
    var menu by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    VehicleCard(car, car.status.lastContact(car.record.lastSeen), action = {
        Box {
            IconButton({ menu = true }) { Picture(R.drawable.ic_more, "Edit or forget", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Edit car", style = MaterialTheme.typography.bodyMedium) }, { menu = false; open(GarageView.Edit, -1) },
                    leadingIcon = { Picture(R.drawable.ic_pencil, null, 20) })
                val red = MaterialTheme.colorScheme.error
                DropdownMenuItem({ Text("Forget car", color = red, style = MaterialTheme.typography.bodyMedium) }, { menu = false; forgetting = true },
                    leadingIcon = { Picture(R.drawable.ic_trash, null, 20, red) })
            }
        }
    }) {
        val reading = car.garage.reading
        if (reading == null) AddOdometer { open(GarageView.Edit, -1) }
        else VehicleMetrics(first = {
            Stat(whole(reading.km), "km", reading.date?.let { "On ${dateText(it)}" } ?: "Odometer")
        }, second = {
            val average = car.garage.averageEconomy()
            if (average != null) Stat(economy(average), "km/L", "Average economy")
            else Note("${car.garage.economyNeeds()} to see economy")
        })
        Action("Add fill-up", Modifier.fillMaxWidth().padding(top = Layout.inset).heightIn(min = Layout.footer),
            icon = R.drawable.ic_fuel) { open(GarageView.FillUp, -1) }
    }
    if (forgetting) ForgetCar(car.name, { forgetting = false }, forget)
}

// Asked for until something names the odometer. Every fill-up and service does too.
@Composable
private fun AddOdometer(onClick: () -> Unit) =
    CardLink("Add odometer reading", "Economy after 2 full tanks", R.drawable.ic_gauge, onClick)

@Composable
private fun Stat(value: String, unit: String, note: String) {
    val suffix = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(buildAnnotatedString {
        append(value)
        withStyle(suffix.toSpanStyle()) { append(" $unit") }
    }, style = MaterialTheme.typography.headlineSmall.digits)
    Note(note)
}

@Composable
internal fun NextService.color() = if (due) MaterialTheme.colorScheme.error else if (soon) MaterialTheme.colorScheme.tertiary else null

@Composable
private fun GarageTiles(car: GarageCar, trips: Pair<Int, Long?>?, available: Dp, open: (GarageView) -> Unit) {
    val today = LocalDate.now()
    val garage = car.garage
    val next = garage.nextService(today)
    val fill = garage.fillsByDate().firstOrNull()?.let { garage.fills[it] }
    val lastTrip = trips?.second?.let { recentDate(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString(), today) }
    val count = when (trips?.first) {
        null -> "Recorded drives"
        0 -> "No trips yet"
        1 -> "1 trip"
        else -> "${whole(trips.first)} trips"
    }
    val destinations = listOf(
        Destination("Services", R.drawable.ic_wrench, GarageView.Services,
            next?.left?.let { "${it.first} ${it.second}" } ?: if (garage.services.isEmpty()) "Log a service" else "No reminder",
            next?.color()),
        Destination("Fuel", R.drawable.ic_fuel, GarageView.Fuel,
            fill?.let { "%.2f L · %s".format(it.litres, recentDate(it.date, today)) } ?: "Log a fill-up"),
        Destination("Trips", R.drawable.ic_route, GarageView.Trips, listOfNotNull(count, lastTrip).joinToString(" · ")),
        Destination("Car details", R.drawable.ic_car_front, GarageView.Details, garage.registration.ifBlank { "Add registration" })
    )
    NavigationGrid(destinations, available, Modifier, open)
}

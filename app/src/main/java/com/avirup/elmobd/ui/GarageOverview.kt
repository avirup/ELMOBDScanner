package com.avirup.elmobd.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.NextService
import com.avirup.elmobd.vehicles.nextService
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val gap = 12.dp
// The usual height of the car card. The tiles share what it leaves.
private val cardHeight = 326.dp

@Composable
internal fun GarageOverview(app: ScannerApp, car: GarageCar, note: String?, menu: @Composable () -> Unit, back: () -> Unit,
                            open: (GarageView, Int) -> Unit) {
    val trip by app.scanner.trip.state.collectAsStateWithLifecycle()
    val trips = historyValue(car.record.id, trip.opened, trip.active) {
        if (trip.opened) runCatching { app.history.list().filter { it.car == car.record.id } }.getOrNull() else null
    }
    OverviewPage(car, trips?.let { list -> list.size to list.firstOrNull()?.started }, note, menu, back, open,
        { app.scanner.renameCar(car.record.id, it) }) {
            app.scanner.forgetCar(car.record.id)
            liveOrders(app).edit().remove(car.record.id).apply()
        }
}

// "trips" is their number and the start of the last one. Null until they were read.
@Composable
internal fun OverviewPage(car: GarageCar, trips: Pair<Int, Long?>?, note: String?, menu: @Composable () -> Unit, back: () -> Unit,
                          open: (GarageView, Int) -> Unit, rename: (String) -> Unit, forget: () -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        val wide = maxWidth > maxHeight
        val tile = ((maxHeight - 64.dp - (if (wide) 0.dp else cardHeight + gap) - gap - 20.dp) / 2).coerceIn(112.dp, 170.dp)
        Column {
            PageTitle("Garage", back, action = menu)
            val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)
            if (wide) Row(page, Arrangement.spacedBy(gap)) {
                Column(Modifier.weight(1f)) {
                    note?.let { Note(it, Modifier.padding(bottom = gap)) }
                    CarCard(car, open, rename, forget)
                }
                Tiles(car, trips, tile, Modifier.weight(1f), open)
            } else Column(page, Arrangement.spacedBy(gap)) {
                note?.let { Note(it) }
                CarCard(car, open, rename, forget)
                Tiles(car, trips, tile, Modifier, open)
            }
        }
    }

@Composable
private fun CarCard(car: GarageCar, open: (GarageView, Int) -> Unit, rename: (String) -> Unit, forget: () -> Unit) = GlowCard {
    var menu by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    Row {
        Column(Modifier.weight(1f)) {
            val here = car.status == CarStatus.Connected
            val color = if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(car.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge)
                Box(Modifier.padding(start = 9.dp).size(9.dp).then(if (here) Modifier.background(color, CircleShape) else Modifier.border(1.5.dp, color, CircleShape)))
            }
            Text(car.statusText, color = color, style = MaterialTheme.typography.labelMedium)
        }
        Box(Modifier.offset(x = 12.dp, y = (-6).dp)) {
            IconButton({ menu = true }) { Picture(R.drawable.ic_more, "Rename or forget", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Rename", style = MaterialTheme.typography.bodyMedium) }, { menu = false; renaming = true },
                    leadingIcon = { Picture(R.drawable.ic_pencil, null, 20) })
                val red = MaterialTheme.colorScheme.error
                DropdownMenuItem({ Text("Forget car", color = red, style = MaterialTheme.typography.bodyMedium) }, { menu = false; forgetting = true },
                    leadingIcon = { Picture(R.drawable.ic_trash, null, 20, red) })
            }
        }
    }
    CarPicture(Modifier.padding(top = 6.dp, bottom = 14.dp))
    val reading = car.garage.reading
    if (reading == null) AddOdometer { open(GarageView.Odometer, -1) } else Row(Modifier.height(IntrinsicSize.Min)) {
        Stat(whole(reading.km), "km", reading.date?.let { "On ${dateText(it)}" } ?: "Odometer")
        VerticalDivider(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.outline)
        val average = car.garage.averageEconomy()
        if (average != null) Stat(economy(average), "km/L", "Average economy")
        // Not in the style of a number, so that it is not taken for one.
        else Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(car.garage.economyNeeds(), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Text("to see economy", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
        }
    }
    Action("Add fill-up", Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 52.dp), icon = R.drawable.ic_fuel) { open(GarageView.FillUp, -1) }
    if (renaming) RenameCar(car.record.name.orEmpty(), { renaming = false }, rename)
    if (forgetting) ForgetCar(car.name, { forgetting = false }, forget)
}

@Composable
internal fun CarPicture(modifier: Modifier = Modifier, height: Dp = 92.dp) =
    Image(painterResource(R.drawable.car_side), null, modifier.fillMaxWidth().height(height))

// Asked for until something names the odometer. Every fill-up and service does too.
@Composable
private fun AddOdometer(onClick: () -> Unit) =
    Surface(onClick, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.background.copy(alpha = 0.4f)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 10.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(R.drawable.ic_gauge, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Add odometer reading", style = MaterialTheme.typography.bodyMedium)
                Text("Economy after 2 full tanks", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            Picture(R.drawable.ic_chevron_right, null, 18, MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

@Composable
private fun RowScope.Stat(value: String, unit: String, note: String) = Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
    Row {
        Text(value, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall.digits)
        Note(unit, Modifier.alignByBaseline().padding(start = 4.dp))
    }
    Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
}

@Composable
internal fun NextService.color() = if (due) MaterialTheme.colorScheme.error else if (soon) MaterialTheme.colorScheme.tertiary else null

@Composable
private fun Tiles(car: GarageCar, trips: Pair<Int, Long?>?, height: Dp, modifier: Modifier, open: (GarageView, Int) -> Unit) {
    val today = LocalDate.now()
    val garage = car.garage
    val next = garage.nextService(today)
    val fill = garage.fillsByDate().firstOrNull()?.let { garage.fills[it] }
    val lastTrip = trips?.second?.let { recentDate(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString(), today) }
    Column(modifier, Arrangement.spacedBy(gap)) {
        Row(Modifier.heightIn(min = height).height(IntrinsicSize.Min), Arrangement.spacedBy(gap)) {
            Tile("Services", R.drawable.ic_wrench, next?.left?.let { "${it.first} ${it.second}" } ?: if (garage.services.isEmpty()) "Log a service" else "No reminder",
                next?.color()) { open(GarageView.Services, -1) }
            Tile("Fuel", R.drawable.ic_fuel, fill?.let { "%.2f L · %s".format(it.litres, recentDate(it.date, today)) } ?: "Log a fill-up") { open(GarageView.Fuel, -1) }
        }
        Row(Modifier.heightIn(min = height).height(IntrinsicSize.Min), Arrangement.spacedBy(gap)) {
            Tile("Trips", R.drawable.ic_route, if (trips == null) "Recorded drives" else if (trips.first == 0) "No trips yet"
                else "${trips.first} ${if (trips.first == 1) "trip" else "trips"} · $lastTrip") { open(GarageView.Trips, -1) }
            Tile("Car details", R.drawable.ic_car_front, garage.registration.ifBlank { "Add registration" }) { open(GarageView.Details, -1) }
        }
    }
}

@Composable
private fun RowScope.Tile(title: String, icon: Int, note: String, alert: Color? = null, onClick: () -> Unit) =
    Surface(onClick, Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Picture(icon, null, 40, alert ?: MaterialTheme.colorScheme.primary)
            Text(title, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
            Text(note, color = alert ?: MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall.digits)
        }
    }

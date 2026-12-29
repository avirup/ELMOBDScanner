package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.vehicles.Energy
import com.avirup.elmobd.vehicles.Garage
import java.time.LocalDate

@Composable
internal fun rememberMoney(): Money {
    val context = LocalContext.current
    return remember(context) { Money.of(context) }
}

@Composable
internal fun FuelScreen(car: GarageCar, list: LazyListState, back: () -> Unit, open: (GarageView, Int) -> Unit) {
    val garage = car.garage
    val money = rememberMoney()
    val tanks = remember(garage) { garage.tanks() }
    val order = remember(garage) { garage.fillsByDate() }
    CardPage("Fuel", back, car.name, footer = { FooterAction("Add fill-up", R.drawable.ic_plus) { open(GarageView.FillUp, -1) } }) {
        LazyColumn(Modifier.weight(1f), list, PaddingValues(bottom = 8.dp)) {
            item {
                GlowCard {
                    if (tanks.isEmpty()) {
                        Text("No economy yet", style = MaterialTheme.typography.titleLarge)
                        Note("Log two full tanks and every partial fill between them.", Modifier.padding(top = 4.dp))
                    } else Row {
                        val last = tanks.last()
                        Big(economy(garage.averageEconomy() ?: 0.0), "km/L", if (tanks.size == 1) "From one full tank" else "Average of ${tanks.size} full tanks")
                        last.cost?.takeIf { it > 0 }?.let { Big(money.rate(it / last.distance), "per km", "Latest tank") }
                    }
                }
            }
            if (order.isNotEmpty()) item { CardTitle("Fill-ups · ${order.size}", "%.2f L".format(garage.fills.sumOf { it.litres })) }
            items(order.size, key = { order[it] }) { row ->
                val fill = garage.fills[order[row]]
                val tank = tanks.find { it.end == fill }
                ListCard(row, order.size, { open(GarageView.FillUp, order[row]) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(dateText(fill.date), style = MaterialTheme.typography.titleMedium.digits)
                            Note(listOfNotNull(kmText(fill.km), "%.2f L".format(fill.litres), fill.cost?.let(money::total)).joinToString(" · "))
                        }
                        // Only a tank between two full ones has an economy.
                        Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.End) {
                            if (tank != null) Text(economy(tank.kmPerLitre), style = MaterialTheme.typography.titleMedium.digits)
                            Note(if (tank != null) "km/L" else if (fill.full) "First full" else "Partial")
                        }
                    }
                }
            }
            item {
                CardTitle("Fuel use while driving")
                PlainCard {
                    CardLink("Fuel estimate", garage.model?.let { "${it.displacementCc} cc · correction ×${it.correction.typed()}" }
                        ?: "Off. For cars that do not report their fuel use.", R.drawable.ic_gauge) { open(GarageView.FuelModel, -1) }
                    if (garage.model != null && tanks.isNotEmpty()) {
                        CardDivider()
                        CardLink("Calibrate from the latest tank", null, R.drawable.ic_sliders_horizontal) { open(GarageView.Calibration, -1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Big(value: String, unit: String, note: String) = Column(Modifier.weight(1f)) {
    Row {
        Text(value, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineLarge.digits)
        Note(unit, Modifier.alignByBaseline().padding(start = 5.dp))
    }
    Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
}

@Composable
internal fun FillUpForm(car: GarageCar, index: Int, back: () -> Unit, save: (Garage) -> Unit) {
    val garage = car.garage
    val old = garage.fills.getOrNull(index)
    val today = LocalDate.now()
    val money = rememberMoney()
    var date by rememberSaveable { mutableStateOf(old?.date ?: today.toString()) }
    var km by rememberSaveable { mutableStateOf(old?.km?.toString().orEmpty()) }
    var litres by rememberSaveable { mutableStateOf(old?.litres?.typed().orEmpty()) }
    var cost by rememberSaveable { mutableStateOf(old?.cost?.typed().orEmpty()) }
    var full by rememberSaveable { mutableStateOf(old?.full ?: true) }
    var fuel by rememberSaveable { mutableStateOf(old?.fuel ?: garage.fillsByDate().firstOrNull()?.let { garage.fills[it].fuel } ?: car.file?.vehicle?.energy?.name.orEmpty()) }
    var station by rememberSaveable { mutableStateOf(old?.station.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(old?.notes.orEmpty()) }
    var more by rememberSaveable { mutableStateOf(old != null) }
    val input = FillInput(date, km, litres, cost, full, fuel, station, notes)
    val check = FillCheck(garage, old, input, today)
    FormPage(if (old == null) "Add fill-up" else "Edit fill-up", car.name, back, if (old == null) "Save fill-up" else "Save changes",
        check.saved?.let { { save(it) } }, old?.let { { save(garage.copy(fills = garage.fills - it)) } }) {
        VisitPair { slot ->
            DateField("Date", date, slot) { date = it }
            Field("Odometer", km, slot, "km", if (old == null) garage.currentKm?.let { "Last was ${kmText(it)}" } else null, check.kmError,
                KeyboardType.Number, longest = 7) { km = it }
        }
        GlowCard {
            Text("Fuel and payment", style = MaterialTheme.typography.titleMedium)
            Field("Fuel added", litres, Modifier.padding(top = 12.dp), "L", error = check.litresError,
                keyboard = KeyboardType.Decimal, longest = 8) { litres = it }
            Field("Amount paid (optional)", cost, Modifier.padding(top = 10.dp), money.sign, error = check.costError,
                keyboard = KeyboardType.Decimal, longest = 10) { cost = it }
            Row(Modifier.fillMaxWidth().toggleable(full, role = Role.Switch) { full = it }.padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("Full tank", style = MaterialTheme.typography.titleSmall)
                    if (!full) Note("Economy updates at the next full tank.")
                }
                Switch(full, onCheckedChange = null)
            }
        }
        check.pricePerLitre?.let { price ->
            Text("${money.rate(price)} per litre", Modifier.padding(horizontal = 4.dp),
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium.digits)
        }
        VisitOptions("Fuel type, station and notes", input.detailsSummary(), more, { more = !more }) {
            Field("Fuel type", fuel) { fuel = it }
            Field("Station (optional)", station) { station = it }
            Field("Notes (optional)", notes, lines = 2, longest = 500) { notes = it }
        }
    }
}

@Composable
internal fun FuelModelForm(car: GarageCar, back: () -> Unit, save: (Garage) -> Unit) {
    val model = car.garage.model
    val vehicle = car.file?.vehicle
    val petrol = vehicle?.energy == Energy.Petrol
    var cc by rememberSaveable { mutableStateOf((model?.displacementCc ?: vehicle?.engineCc)?.toString().orEmpty()) }
    var efficiency by rememberSaveable { mutableStateOf((model?.efficiencyPercent ?: 80.0).typed()) }
    var air by rememberSaveable { mutableStateOf((model?.airFuelRatio ?: if (petrol) 14.7 else null)?.typed().orEmpty()) }
    var density by rememberSaveable { mutableStateOf((model?.gramsPerLitre ?: if (petrol) 740.0 else null)?.typed().orEmpty()) }
    var correction by rememberSaveable { mutableStateOf((model?.correction ?: 1.0).typed()) }
    val next = fuelModel(cc, efficiency, air, density, correction)
    FormPage("Fuel estimate", car.name, back, if (model == null) "Turn on estimate" else "Save", next?.let { { save(car.garage.copy(model = it)) } }) {
        Note("Estimates fuel from engine speed, air pressure and temperature, for cars that do not report it. Only for four-stroke engines.")
        @Composable fun RowScope.number(label: String, value: String, unit: String?, change: (String) -> Unit) =
            Field(label, value, Modifier.weight(1f), unit, keyboard = KeyboardType.Decimal, longest = 10, change = change)
        FieldRow { number("Engine size", cc, "cc") { cc = it } }
        CardTitle("Advanced", above = 6.dp)
        FieldRow {
            number("Vol. efficiency", efficiency, "%") { efficiency = it }
            number("Air/fuel ratio", air, null) { air = it }
        }
        FieldRow {
            number("Fuel density", density, "g/L") { density = it }
            number("Correction", correction, "×") { correction = it }
        }
        Note((if (petrol && model == null) "Petrol starting values. Check them for your car. " else "Check these values for your car. ") +
            "Fuel cut and enrichment are not included.")
        if (next == null) Note("Some values are missing or out of range.")
        if (model != null) Action("Turn off estimate", Modifier.fillMaxWidth(), secondary = true) { save(car.garage.copy(model = null)) }
    }
}

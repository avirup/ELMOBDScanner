package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.vehicles.*
import java.time.LocalDate

private fun String.number() = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
private fun String.distance() = trim().toIntOrNull()?.takeIf { it >= 0 }
private fun String.date() = runCatching { LocalDate.parse(trim()) }.getOrNull()?.takeIf { it.year in 1..9999 }?.toString()

@Composable
internal fun GarageEditor(garage: Garage, kind: Edit, index: Int, vehicle: VehicleDetails?, close: () -> Unit, save: (Garage) -> Unit) {
    val fill = garage.fills.getOrNull(index).takeIf { kind == Edit.FillUp }
    val service = garage.services.getOrNull(index).takeIf { kind == Edit.Maintenance }
    val model = garage.model
    val title = when (kind) {
        Edit.Details -> "Vehicle details"
        Edit.Model -> "Four-stroke fuel estimate"
        Edit.FillUp -> "Fill-up"
        Edit.Maintenance -> "Service"
    }
    var full by rememberSaveable { mutableStateOf(fill?.full ?: false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val removed = when {
        fill != null -> garage.copy(fills = garage.fills - fill)
        service != null -> garage.copy(services = garage.services - service)
        kind == Edit.Model && model != null -> garage.copy(model = null)
        else -> null
    }
    val petrol = vehicle?.energy == Energy.Petrol
    val fields = when (kind) {
        Edit.Details -> listOf("Registration" to garage.registration, "Odometer (km)" to garage.odometer)
        Edit.Model -> listOf("Engine size (cc)" to (model?.displacementCc ?: vehicle?.engineCc),
            "Volumetric efficiency (%)" to (model?.efficiencyPercent ?: 80),
            "Air/fuel mass ratio" to (model?.airFuelRatio ?: if (petrol) 14.7 else null),
            "Fuel density (g/L)" to (model?.gramsPerLitre ?: if (petrol) 740 else null),
            "Correction factor" to (model?.correction ?: 1))
        else -> listOf("Date (YYYY-MM-DD)" to (fill?.date ?: service?.date ?: LocalDate.now()),
            "Odometer (km)" to (fill?.km ?: service?.km ?: garage.currentKm),
            "Amount paid (optional)" to (fill?.cost ?: service?.cost)) +
            if (kind == Edit.FillUp) listOf("Litres" to fill?.litres,
                "Fuel type" to (fill?.fuel ?: vehicle?.energy?.name), "Station" to fill?.station, "Notes" to fill?.notes)
            else listOf("Work done" to service?.work,
                "Service interval (km)" to service?.let { it.nextKm?.minus(it.km) },
                "Next date (YYYY-MM-DD)" to service?.nextDate, "Notes" to service?.notes)
    }
    val values = fields.map { rememberSaveable { mutableStateOf(it.second?.toString().orEmpty()) } }
    val text = values.map { it.value.trim() }
    var expanded by rememberSaveable { mutableStateOf(!petrol || model != null) }
    var details by rememberSaveable { mutableStateOf(fill != null) }
    val next = when (kind) {
        Edit.Details -> if (text[1].isBlank() || text[1].distance() != null)
            garage.copy(registration = text[0], odometer = text[1].distance()) else null
        Edit.Model -> runCatching {
            garage.copy(model = FuelModel(requireNotNull(text[0].distance()), requireNotNull(text[1].number()),
                requireNotNull(text[2].number()), requireNotNull(text[3].number()), requireNotNull(text[4].number())))
        }.getOrNull()
        else -> {
            val date = text[0].date()
            val km = text[1].distance()
            val cost = text[2].number()
            val litres = text[3].number()
            val interval = text[4].distance()
            val due = text[5].date()
            when {
                date == null || date > LocalDate.now().toString() || km == null ||
                    text[2].isNotEmpty() && (cost == null || cost < 0) -> null
                kind == Edit.FillUp -> {
                    val others = removed?.fills ?: garage.fills
                    if (litres == null || litres <= 0 || others.any { it.km == km }) null
                    else garage.copy(fills = others + Fill(date, km, litres, cost, full, text[4], text[5], text[6]))
                }
                text[3].isBlank() || text[4].isNotEmpty() && (interval == null || interval !in 1..Int.MAX_VALUE - km) ||
                    text[5].isNotEmpty() && (due == null || due <= date) -> null
                else -> garage.copy(services = (removed?.services ?: garage.services) +
                    Service(date, text[3], km, interval?.plus(km), cost, due, text[6]))
            }
        }
    }
    if (deleting && removed != null) {
        AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Remove this entry?") },
            confirmButton = { TextButton({ save(removed) }) { Text("Remove") } },
            dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
        return
    }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (kind) {
                Edit.Model -> Note(if (petrol && model == null)
                    "Check engine size. Petrol assumptions are 80% efficiency, 14.7 air/fuel and 740 g/L. Fuel cut and enrichment are excluded."
                    else "Verify fuel properties and efficiency. This model excludes fuel cut and enrichment.")
                Edit.Details -> Note("The latest odometer includes any higher fill-up or service reading.")
                Edit.FillUp -> Note("Use a distinct odometer reading for each fill-up.")
                Edit.Maintenance -> Note("Optional reminders use the first limit reached. Repeat the work name to replace a reminder.")
            }
            @Composable fun field(i: Int) {
                OutlinedTextField(values[i].value, { if (it.length <= 100) values[i].value = it },
                    label = { Text(fields[i].first) }, singleLine = true)
            }
            when (kind) {
                Edit.Details -> { field(0); field(1) }
                Edit.Model -> {
                    field(0)
                    TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide advanced settings" else "Advanced settings") }
                    if (expanded) for (i in 1..4) field(i)
                }
                Edit.FillUp -> {
                    field(1)
                    field(3)
                    field(2)
                    next?.fills?.lastOrNull()?.pricePerLitre?.let { Note("%.2f per litre".format(it)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(full, { full = it })
                        Text("Filled to full")
                    }
                    TextButton({ details = !details }) { Text("${text[0]} · Date, fuel and notes") }
                    if (details) { field(0); field(4); field(5); field(6) }
                }
                Edit.Maintenance -> {
                    for (i in listOf(3, 0, 1, 2, 6, 4, 5)) field(i)
                    Row {
                        for (months in listOf(6L, 12L)) TextButton({
                            text[0].date()?.let { values[5].value = LocalDate.parse(it).plusMonths(months).toString() }
                        }) { Text("+$months months") }
                    }
                }
            }
            if (next == null) Note(when (kind) {
                Edit.FillUp -> "Check the date, odometer, positive litres and amount paid."
                Edit.Maintenance -> "Check work, date, mileage and cost. Any reminder must follow this service."
                Edit.Model -> "Check engine size and advanced settings."
                Edit.Details -> "Enter a non-negative whole number of kilometres."
            })
            if (removed != null) TextButton({ deleting = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton({ next?.let(save) }, enabled = next != null) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

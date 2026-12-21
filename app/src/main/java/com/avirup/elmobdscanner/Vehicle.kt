package com.avirup.elmobdscanner

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

internal data class Entry(
    val kind: String, val date: String, val km: Int, val label: String,
    val litres: Double?, val price: Double?, val full: Boolean, val model: Double?,
    val notes: String, val id: String = UUID.randomUUID().toString()
) {
    fun json() = JSONObject().put("kind", kind).put("date", date).put("km", km)
        .put("label", label).put("litres", litres).put("price", price).put("full", full)
        .put("model", model).put("notes", notes).put("id", id)

    companion object {
        fun read(o: JSONObject) = Entry(o.getString("kind"), o.getString("date"), o.getInt("km"),
            o.getString("label"), o.optDouble("litres").takeIf { it.isFinite() },
            o.optDouble("price").takeIf { it.isFinite() }, o.getBoolean("full"),
            o.optDouble("model").takeIf { it.isFinite() }, o.getString("notes"), o.getString("id"))
    }
}

internal class Garage(context: Context) {
    private val prefs = context.getSharedPreferences("garage", Context.MODE_PRIVATE)
    private val legacy = if (prefs.contains("legacyProfile")) prefs.getBoolean("legacyProfile",false)
        else (java.io.File(context.filesDir,"sessions").list()?.any { it.startsWith("Eon-") } == true)
            .also { prefs.edit().putBoolean("legacyProfile",it).apply() }
    var name by mutableStateOf(prefs.getString("name", if (legacy) "Eon" else "Vehicle")!!)
    var plate by mutableStateOf(prefs.getString("plate", if (legacy) "WB02AB2767" else "")!!)
    var odometer by mutableIntStateOf(prefs.getInt("km", 0))
    var records by mutableStateOf(JSONArray(prefs.getString("entries", "[]")!!).let { data ->
        List(data.length()) { Entry.read(data.getJSONObject(it)) }
    })
    val fills get() = records.filter { it.kind == "Fuel" }.sortedBy { it.km }
    val tanks get() = fills.let { list ->
        list.filter { it.full }.zipWithNext { start, end ->
            val added = list.filter { it.km > start.km && it.km <= end.km }
            Tank(end, end.km - start.km, added.sumOf { it.litres!! },
                added.takeIf { it.all { r -> r.price != null } }?.sumOf { it.price!! * it.litres!! })
        }
    }
    val factor: Double? get() {
        val valid = tanks.filter { it.end.model != null }
        return if (valid.isEmpty()) null else valid.sumOf { it.litres } / valid.sumOf { it.end.model!! }
    }

    fun save() {
        prefs.edit().putString("name", name).putString("plate", plate).putInt("km", odometer)
            .putString("entries", JSONArray(records.map { it.json() }).toString()).apply()
    }

    fun replace(old: Entry?, new: Entry?) {
        val prior = tanks.associate { it.end.id to (it.km to it.litres) }
        records = records.filterNot { it.id == old?.id } + listOfNotNull(new)
        // Invalidate model inputs if a correction changes the interval they describe.
        val current = tanks.associate { it.end.id to (it.km to it.litres) }
        records = records.map {
            if (it.model != null && it.id != new?.id && prior[it.id] != current[it.id])
                it.copy(model = null) else it
        }
        if (new != null && new.kind != "Reminder") odometer = maxOf(odometer, new.km)
        save()
    }
}

internal data class Tank(val end: Entry, val km: Int, val litres: Double, val cost: Double?)
internal fun Double.display2() = "%.2f".format(this)

@Composable
internal fun VehicleScreen(garage: Garage, eon: Boolean) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var form by rememberSaveable { mutableStateOf("") }
    var editId by rememberSaveable { mutableStateOf("") }
    fun edit(kind: String, entry: Entry? = null) {
        editId = entry?.id.orEmpty()
        form = kind
    }
    val type = MaterialTheme.typography
    Text("${garage.name}  ${garage.plate}", Modifier.padding(top = 16.dp), style = type.headlineSmall)
    Text("D-Lite+ · October 2012", color = colors.onSurfaceVariant)
    TabRow(tab, modifier = Modifier.padding(top = 12.dp), containerColor = colors.background) {
        listOf("Overview","Fuel","Service").forEachIndexed { i, title ->
            Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
        }
    }
    when (tab) {
        0 -> {
            SectionLabel("Odometer · manual")
            Text(if (garage.odometer > 0) "%,d km".format(garage.odometer) else "No reading yet",
                style = type.headlineLarge)
            TextButton(onClick = { edit("Vehicle details") }) { Text("Edit vehicle and odometer") }
            if (eon) {
                SectionLabel("Specifications")
                InfoRow("Engine", "814 cc · 3 cylinders")
                InfoRow("Fuel system", "Petrol · MPI")
                InfoRow("Transmission", "5-speed manual")
                InfoRow("Emission standard", "BS IV")
            }
            SectionLabel("Records")
            TestRow("Refuelling and calibration", "${garage.fills.size} entries") { tab = 1 }
            val due = garage.records.count { it.kind == "Reminder" && it.due(garage.odometer) }
            TestRow("Maintenance and reminders", "$due due") { tab = 2 }
        }
        1 -> {
            if (eon) FuelSetup(garage)
            val tanks = garage.tanks
            SectionLabel("Tank-to-tank economy")
            if (tanks.isEmpty()) Text("Log two full tanks and every partial fill between them.")
            else {
                val totalKm = tanks.sumOf { it.km.toLong() }
                val totalLitres = tanks.sumOf { it.litres }
                Text("${(totalKm / totalLitres).display2()} km/L", style = type.headlineLarge)
                Text("$totalKm km · ${totalLitres.display2()} L · ${tanks.size} intervals")
                InfoRow("Model correction", garage.factor?.let { "%.4f ×".format(it) } ?: "Awaiting model totals")
            }
            Button(onClick = { edit("Fuel") }, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                Text("Log refuelling")
            }
            SectionLabel("Refuelling history")
            for (item in garage.fills.reversed()) {
                val tank = tanks.find { it.end.id == item.id }
                val note = buildString {
                    append("${item.km} km · ${item.label} · " + if (item.full) "Full" else "Partial")
                    item.price?.let { append(" · ₹${(it * item.litres!!).display2()}") }
                    if (tank != null) {
                        append("\n${tank.km} km · ${(tank.km / tank.litres).display2()} km/L")
                        tank.cost?.let { append(" · ₹${(it / tank.km).display2()}/km") }
                    }
                    if (item.notes.isNotBlank()) append("\n${item.notes}")
                }
                TestRow("${item.date} · ${item.litres} L", note) { edit("Fuel", item) }
            }
        }
        else -> {
            for (kind in listOf("Reminder","Service")) {
                SectionLabel(if (kind == "Reminder") "Service reminders" else "Maintenance history")
                val entries = garage.records.filter { it.kind == kind }.sortedBy { it.date }
                if (entries.isEmpty()) Text(if (kind == "Reminder") "No reminders set." else "No work logged.")
                for (e in if (kind == "Reminder") entries else entries.reversed()) {
                    TestRow((if (kind == "Reminder" && e.due(garage.odometer)) "Due · " else "") + e.label,
                        listOf(e.date, if (e.km > 0) "${e.km} km" else "", e.notes)
                            .filter { it.isNotBlank() }.joinToString(" · ")) { edit(kind, e) }
                }
                TextButton(onClick = { edit(kind) }) {
                    Text(if (kind == "Reminder") "Set reminder" else "Add service record")
                }
            }
        }
    }
    if (form.isNotEmpty()) key(form, editId) {
        VehicleForm(garage, form, garage.records.find { it.id == editId }) { form = "" }
    }
}

private fun Entry.due(current: Int) = (km > 0 && current >= km) ||
    (date.isNotEmpty() && date <= LocalDate.now().toString())

@Composable
private fun VehicleForm(g: Garage, kind: String, old: Entry?, close: () -> Unit) {
    val profile = kind == "Vehicle details"
    val fuel = kind == "Fuel"
    val reminder = kind == "Reminder"
    var date by rememberSaveable { mutableStateOf(old?.date ?: if (reminder) "" else LocalDate.now().toString()) }
    var km by rememberSaveable { mutableStateOf((old?.km ?: if (reminder) 0 else g.odometer).takeIf { it > 0 }?.toString().orEmpty()) }
    var label by rememberSaveable { mutableStateOf(old?.label ?: if (profile) g.name else if (fuel) "E20" else "") }
    var plate by rememberSaveable { mutableStateOf(g.plate) }
    var notes by rememberSaveable { mutableStateOf(old?.notes.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(old?.litres?.toString().orEmpty()) }
    var price by rememberSaveable { mutableStateOf(old?.price?.toString().orEmpty()) }
    var estimate by rememberSaveable { mutableStateOf(old?.model?.toString().orEmpty()) }
    var full by rememberSaveable { mutableStateOf(old?.full ?: true) }
    var error by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    val mileage = km.toIntOrNull() ?: 0
    val earlier = g.fills.any { it.id != old?.id && it.full && it.km < mileage }
    fun positive(value: String) = value.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    fun save() {
        val day = runCatching { LocalDate.parse(date) }.getOrNull()
        val others = g.fills.filter { it.id != old?.id }
        error = when {
            label.isBlank() || (profile && plate.isBlank()) -> "Enter the required details."
            !profile && !(reminder && date.isEmpty()) && day == null -> "Use YYYY-MM-DD."
            !profile && !reminder && day!!.isAfter(LocalDate.now()) -> "Enter a past or current date."
            km.isNotEmpty() && mileage <= 0 -> "Enter a positive whole odometer reading."
            !profile && mileage == 0 && (!reminder || date.isEmpty()) -> "Enter the odometer reading."
            profile && mileage < (g.records.filter { it.kind != "Reminder" }.maxOfOrNull { it.km } ?: 0) ->
                "Reading is below a saved fill or service."
            fuel && positive(amount) == null -> "Enter litres greater than zero."
            fuel && price.isNotBlank() && positive(price) == null -> "Check the price."
            fuel && full && earlier && estimate.isNotBlank() && positive(estimate) == null -> "Check model litres."
            fuel && others.any { it.km == mileage || (it.km < mileage && it.date > date) ||
                (it.km > mileage && it.date < date) } -> "Check the date and mileage against other fills."
            else -> ""
        }
        if (error.isNotEmpty()) return
        if (profile) {
            g.name = label.trim()
            g.plate = plate.trim().uppercase()
            g.odometer = mileage
            g.save()
        } else g.replace(old, Entry(kind, date, mileage, label.trim(), positive(amount), positive(price),
            full, if (fuel && full && earlier) positive(estimate) else null, notes.trim(), old?.id ?: UUID.randomUUID().toString()))
        close()
    }
    AlertDialog(onDismissRequest = close, title = { Text(if (deleting) "Remove this record?" else kind) },
        text = {
            if (deleting) Text("The manual odometer will stay unchanged.")
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!profile) EntryField(if (reminder) "Due date · YYYY-MM-DD" else "Date · YYYY-MM-DD", date) { date = it }
                EntryField(when { profile -> "Car name"; fuel -> "Blend"; reminder -> "Service due"; else -> "Work done" }, label) {
                    label = it.take(if (profile) 10 else 90)
                }
                if (profile) EntryField("Registration", plate) { plate = it.take(14) }
                EntryField(if (reminder) "Due at km" else "Odometer · km", km, true) { km = it }
                if (reminder) Text("Enter a date, distance or both. The first one reached marks it due.", style = MaterialTheme.typography.bodySmall)
                if (fuel) {
                    EntryField("Litres", amount, true) { amount = it }
                    EntryField("₹ per litre · optional", price, true) { price = it }
                    ToggleRow("Full tank", full, true) { full = it }
                    if (full && earlier) {
                        EntryField("Model litres · optional", estimate, true) { estimate = it }
                        Text("Only enter the uncorrected model total if every trip since the previous full tank was logged with the same model.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (!profile) EntryField(if (fuel) "Station / notes" else "Notes", notes) { notes = it }
                if (old != null) TextButton(onClick = { deleting = true }) { Text("Remove record", color = colors.error) }
            }
        },
        confirmButton = {
            Column {
                if (error.isNotEmpty() && !deleting) Text(error, color = colors.error)
                TextButton(onClick = { if (deleting) { g.replace(old, null); close() } else save() }) {
                    Text(if (deleting) "Remove" else "Save")
                }
            }
        }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
internal fun EntryField(title: String, value: String, numeric: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(160)) }, label = { Text(title) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text))
}

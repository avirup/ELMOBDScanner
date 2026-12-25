package com.avirup.elmobdscanner

import android.content.Context
import android.content.SharedPreferences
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
import com.avirup.elmobdscanner.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

internal const val OTHER_VEHICLE = "Other vehicle"

// One local profile: the driver's own details for one car. They stay on this phone and never enter
// a vehicle file. The ID is random and says nothing about the car. An empty ID means nothing is chosen.
internal class Garage(private val context: Context, val id: String, private val prefs: SharedPreferences,
                      // The only profile before Alpha 30H4.
                      val first: Boolean, private val register: ((Garage) -> Unit)?) {
    val chosen get() = id.isNotEmpty()
    // The vehicle file. Empty for a car without one. Null until the driver says which vehicle older details belong to.
    var file by mutableStateOf(prefs.getString("file", null))
        private set
    var model by mutableStateOf(prefs.getString("model", "")!!)
        private set
    // The driver's own name. Earlier versions saved "Vehicle" when none was entered.
    var name by mutableStateOf(prefs.getString("name", "")!!.takeUnless { it == "Vehicle" }.orEmpty())
    var plate by mutableStateOf(prefs.getString("plate", "")!!)
    val title get() = name.ifBlank { model }.ifBlank { "Vehicle" }
    val label get() = listOf(title, plate).filter { it.isNotBlank() }.joinToString(" · ")
    var identity by mutableStateOf(CarIdentity.parse(prefs.getString("identity", null)))
        private set
    // Empty until the driver enters it. Fuel estimates stay off without it.
    var engine by mutableStateOf(EngineSpec.parse(prefs.getString("engine", null)))
    var fuel by mutableStateOf(FuelConfig.parse(prefs.getString("fuel-v1", null)) ?: FuelConfig())
    // Ratios saved before Alpha 30H4 are found by registration, or by VIN once that is known.
    private var ownGears = prefs.contains("gears")
    private fun olderGears(key: String) = context.getSharedPreferences("dashboard", Context.MODE_PRIVATE).getString("verified-ratios-$key", null)
    var gears by mutableStateOf(prefs.getString("gears", null) ?: plate.takeIf { it.isNotBlank() }?.let(::olderGears).orEmpty())
        private set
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
        val add = register ?: return
        prefs.edit().putString("file", file).putString("model", model)
            .putString("name", name).putString("plate", plate).putInt("km", odometer).putString("engine", engine?.encode())
            .putString("fuel-v1", fuel.encode()).putString("identity", identity?.encode()).putString("gears", gears.takeIf { ownGears })
            .putString("entries", JSONArray(records.map { it.json() }).toString()).apply()
        add(this)
    }

    // Neither saves anything. The first saved detail, trip or remembered car creates the profile.
    fun link(file: String, model: String) {
        this.file = file
        this.model = model
    }
    fun rename(model: String) { this.model = model }

    fun clear() { prefs.edit().clear().apply() }

    fun calibrate(ratios: String) {
        gears = ratios
        ownGears = true
        save()
    }

    fun remember(car: CarIdentity?) {
        if (car == identity) return
        identity = car
        if (!ownGears) car?.vehicleId?.let(::olderGears)?.let {
            gears = it
            ownGears = true
        }
        save()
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
internal fun VehicleScreen(link: AdapterLink, choose: () -> Unit) {
    val garage = link.garages.garage
    if (!garage.chosen) {
        Text("Choose a vehicle first. Its details, fuel log and service records are kept here.", Modifier.padding(vertical = 16.dp))
        Action("Choose your vehicle", onClick = choose)
        return
    }
    val listed = link.vehicles.list?.vehicles?.find { it.current.id == garage.file }
    var file by remember(listed) { mutableStateOf<VehicleFile?>(null) }
    LaunchedEffect(listed) {
        if (listed != null) file = withContext(Dispatchers.IO) { runCatching { link.vehicles.store.open(listed.current) }.getOrNull() }
    }
    key(garage.id) { VehicleDetails(link, garage, listed, file, choose) }
}

@Composable
private fun VehicleDetails(link: AdapterLink, garage: Garage, listed: ListedVehicle?, file: VehicleFile?, choose: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var form by rememberSaveable { mutableStateOf("") }
    var editId by rememberSaveable { mutableStateOf("") }
    fun edit(kind: String, entry: Entry? = null) {
        editId = entry?.id.orEmpty()
        form = kind
    }
    val type = MaterialTheme.typography
    Text("${garage.title}  ${garage.plate}".trim(), Modifier.padding(top = 16.dp), style = type.headlineSmall)
    TabRow(tab, modifier = Modifier.padding(top = 12.dp), containerColor = colors.background) {
        listOf("Overview","Fuel","Service").forEachIndexed { i, title ->
            Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
        }
    }
    when (tab) {
        0 -> {
            Spacer(Modifier.height(12.dp))
            ConnectedCar(link, choose)
            SectionLabel("Odometer · manual")
            Text(if (garage.odometer > 0) "%,d km".format(garage.odometer) else "No reading yet",
                style = type.headlineLarge)
            TextButton(onClick = { edit("Vehicle details") }) { Text("Edit vehicle and odometer") }
            SectionLabel("Engine and fuel")
            val engine = garage.engine
            if (engine == null) Text("Not entered. Fuel estimates are off.")
            else {
                InfoRow("Engine", "${engine.cc} cc · ${engine.cylinders} " + if (engine.cylinders == 1) "cylinder" else "cylinders")
                InfoRow("Air-fuel ratio", number(engine.afr))
                InfoRow("Fuel density", number(engine.kgPerLitre) + " kg/L")
            }
            TextButton(onClick = { edit("Engine and fuel") }) { Text(if (engine == null) "Add engine details" else "Edit engine details") }
            SectionLabel("Records")
            TestRow("Refuelling and calibration", "${garage.fills.size} entries") { tab = 1 }
            val due = garage.records.count { it.kind == "Reminder" && it.due(garage.odometer) }
            TestRow("Maintenance and reminders", "$due due") { tab = 2 }
            ProfileActions(link, garage, listed)
        }
        1 -> {
            if (garage.engine != null) FuelSetup(garage)
            else TestRow("Fuel estimates", "Off · add engine details first") { edit("Engine and fuel") }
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
    if (form == "Engine and fuel") EngineForm(garage, file) { form = "" }
    else if (form.isNotEmpty()) key(form, editId) {
        VehicleForm(garage, form, garage.records.find { it.id == editId }) { form = "" }
    }
}

// The file behind this vehicle, a second one of the same model, and removal.
@Composable
private fun ProfileActions(link: AdapterLink, garage: Garage, listed: ListedVehicle?) {
    val garages = link.garages
    val enabled = !link.choiceLocked && !link.managingFiles
    var changing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    SectionLabel("Vehicle file")
    TestRow(listed?.current?.name ?: garage.model.ifBlank { OTHER_VEHICLE },
        listed?.current?.let { it.status + " · version ${it.version}" } ?: "No file. Standard readings work without one.") { if (enabled) changing = true }
    TextButton(enabled = enabled, onClick = garages::addAnother) {
        Text(if (garage.file.isNullOrEmpty()) "Add another vehicle without a file" else "Add another of this model")
    }
    if (garages.owner(garage.id) != null)
        TextButton(enabled = enabled, onClick = { removing = true }) { Text("Remove this vehicle", color = colors.error) }
    if (changing) AlertDialog(onDismissRequest = { changing = false }, title = { Text("Which model is it?") },
        text = {
            Column {
                Text("Your own details stay with this vehicle.")
                VehicleList(link, Modifier.heightIn(max = 380.dp), mine = false) { _, entry ->
                    garages.link(garage, entry)
                    changing = false
                }
            }
        }, confirmButton = { TextButton(onClick = { changing = false }) { Text("Cancel") } })
    if (removing) RemoveVehicle(link, garage) { removing = false }
}

@Composable
private fun RemoveVehicle(link: AdapterLink, garage: Garage, close: () -> Unit) {
    val context = LocalContext.current
    var trips by remember { mutableStateOf<Set<String>?>(null) }
    var also by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val owned = withContext(Dispatchers.IO) { runCatching { link.sessionStore.owners().filterValues { it == garage.id }.keys }.getOrDefault(emptySet()) }
        trips = link.sessions.filter { it in owned }.toSet()
    }
    val found = trips
    AlertDialog(onDismissRequest = close, title = { Text("Remove ${garage.label}?") }, text = {
        Column {
            Text("This deletes its number, name, engine details, odometer, fuel log, service records, gear ratios and remembered car from this phone. The vehicle file stays in the list.")
            if (!found.isNullOrEmpty()) {
                ToggleRow("Also delete its ${found.size} ${if (found.size == 1) "recording" else "recordings"}", also, true) { also = it }
                Note(if (also) "Recordings are deleted permanently." else "Its recordings are kept as Unassigned.")
            }
        }
    }, confirmButton = {
        TextButton(enabled = found != null && !link.choiceLocked && !link.managingFiles, onClick = {
            if (also && found != null) link.deleteRecordings(found, false) { gone ->
                val labels = context.getSharedPreferences("recording-labels", 0).edit()
                for (name in gone) labels.remove("title:$name").remove("notes:$name")
                labels.apply()
            }
            link.garages.remove(garage)
            close()
        }) { Text("Remove", color = colors.error) }
    }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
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
    var label by rememberSaveable { mutableStateOf(old?.label ?: if (profile) g.name else if (fuel) g.fills.lastOrNull()?.label.orEmpty() else "") }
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
            !profile && label.isBlank() -> "Enter the required details."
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
                EntryField(when { profile -> "Your own name for it · optional"; fuel -> "Fuel type"; reminder -> "Service due"; else -> "Work done" }, label) {
                    label = it.take(if (profile) 24 else 90)
                }
                if (profile) EntryField("Vehicle number · optional", plate) { plate = it.take(14) }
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
private fun EngineForm(g: Garage, file: VehicleFile?, close: () -> Unit) {
    fun EngineSpec?.texts() = if (this == null) List(4) { "" } else listOf("$cc","$cylinders",number(afr),number(kgPerLitre))
    var values by rememberSaveable { mutableStateOf(g.engine.texts()) }
    var error by remember { mutableStateOf("") }
    val labels = listOf("Engine size · cc","Cylinders","Air-fuel ratio","Fuel density · kg/L")
    // Suggestions only. The driver still has to save them.
    val hint = file?.engine?.let { e -> listOf(e.cc?.toString(),e.cylinders?.toString(),e.airFuelRatio?.let(::number),e.fuelKgPerLitre?.let(::number)) }
        ?.takeIf { it.any { v -> v != null } }
    AlertDialog(onDismissRequest = close, title = { Text("Engine and fuel") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Check these against your registration certificate or handbook. Leave all four empty to turn fuel estimates off.",
                style = MaterialTheme.typography.bodySmall)
            if (hint != null) TextButton(onClick = { values = hint.map { it.orEmpty() } }) { Text("Fill in from ${file.name}") }
            labels.forEachIndexed { i, label ->
                EntryField(label, values[i], true) { text -> values = values.toMutableList().apply { set(i, text.replace(',', '.')) } }
            }
        }
    }, confirmButton = {
        Column {
            if (error.isNotEmpty()) Text(error, color = colors.error)
            TextButton(onClick = {
                val (cc, cylinders, afr, density) = values.map { it.trim() }
                val spec = EngineSpec.of(cc.toIntOrNull(), cylinders.toIntOrNull(), afr.toDoubleOrNull(), density.toDoubleOrNull())
                if (spec == null && values.any { it.isNotBlank() })
                    error = "Enter all four. Size ${EngineSpec.CC.first}–${EngineSpec.CC.last} cc, up to ${EngineSpec.CYLINDERS.last} cylinders, " +
                        "ratio ${number(EngineSpec.AFR.start)}–${number(EngineSpec.AFR.endInclusive)}, density ${EngineSpec.DENSITY.start}–${EngineSpec.DENSITY.endInclusive}."
                else {
                    g.engine = spec
                    g.save()
                    close()
                }
            }) { Text("Save") }
        }
    }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
internal fun EntryField(title: String, value: String, numeric: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(160)) }, label = { Text(title) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text))
}

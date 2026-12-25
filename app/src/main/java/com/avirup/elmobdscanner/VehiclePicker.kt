package com.avirup.elmobdscanner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.avirup.elmobdscanner.vehicles.CatalogueEntry

@Composable
private fun VehicleRow(name: String, note: String, plate: String, chosen: Boolean, enabled: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = pick)
        .semantics { selected = chosen }.heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (chosen) "✓" else "", Modifier.width(16.dp), colors.primary)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            if (note.isNotEmpty()) Note(note)
        }
        if (plate.isNotEmpty()) Text(plate, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider()
}

// One list of every vehicle file, with the driver's own vehicles first. "pick" gets either a local
// profile or a file. Both are null for a car without a file.
@Composable
internal fun VehicleList(link: AdapterLink, modifier: Modifier, mine: Boolean = true, enabled: Boolean = true,
                         chosen: String = "", pick: (Garage?, CatalogueEntry?) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val files = link.vehicles.list?.vehicles.orEmpty()
    val entries = remember(files) { files.associateBy { it.current.id } }
    val words = search.lowercase().split(' ').filter { it.isNotEmpty() }
    val own = if (!mine) emptyList() else link.garages.all.filter { g ->
        val text = listOf(g.name, g.model, g.plate).joinToString(" ").lowercase()
        words.all { it in text || entries[g.file]?.current?.finds(it) == true }
    }
    val taken = if (mine) link.garages.all.mapNotNull { it.file }.toSet() else emptySet()
    val rest = remember(files, search, taken) { files.filter { it.current.id !in taken && it.current.finds(search) } }
    Column(modifier) {
        OutlinedTextField(search, { search = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Search make, model, year or number") })
        LazyColumn(Modifier.weight(1f, fill = false)) {
            if (own.isNotEmpty()) item { SectionLabel("My vehicles") }
            items(own, key = { "own " + it.id }) { g ->
                val entry = entries[g.file]?.current
                VehicleRow(g.title, listOfNotNull(entry?.name?.takeIf { it != g.title }, entry?.status).joinToString(" · "),
                    g.plate, g.id == chosen, enabled) { pick(g, null) }
            }
            item { SectionLabel("All vehicles") }
            if (link.vehicles.listFailed) item { Text("Could not load vehicle files.") }
            else if (link.vehicles.list == null) item { Text("Loading…") }
            items(rest, key = { it.current.id }) { v ->
                val current = link.garages.garage
                VehicleRow(v.current.name, v.current.status + if (v.imported) " · imported" else "", "",
                    chosen.isNotEmpty() && current.id == chosen && current.file == v.current.id, enabled) { pick(null, v.current) }
            }
            item { VehicleRow(OTHER_VEHICLE, "No file for your car. Standard readings still work", "", false, enabled) { pick(null, null) } }
        }
    }
}

// Opened from the name on Home. Choosing sends nothing and connects nothing.
@Composable
internal fun ChooseVehicle(link: AdapterLink, modifier: Modifier, close: () -> Unit) {
    val garages = link.garages
    val locked = link.choiceLocked
    if (locked) Text("Finish the recording or test first. The vehicle cannot change now.", Modifier.padding(vertical = 8.dp))
    VehicleList(link, modifier, enabled = !locked, chosen = garages.garage.id) { own, entry ->
        val same = own == null && garages.garage.chosen && garages.garage.file == entry?.id && garages.owner(garages.garage.id) == null
        if (!same) garages.use(own ?: garages.fresh(entry))
        close()
    }
}

// Shown once, for details saved before there were several vehicles.
@Composable
internal fun OlderDetailsQuestion(link: AdapterLink) {
    val target = link.garages.unlinked ?: return
    if (link.choiceLocked || link.active) return
    AlertDialog(onDismissRequest = {}, title = { Text("Which vehicle is ${listOf(target.name, target.plate).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "yours" }}?") },
        text = {
            Column {
                Text("Your saved details and recordings belong to this vehicle. Nothing in them changes.")
                VehicleList(link, Modifier.heightIn(max = 380.dp), mine = false) { _, entry -> link.garages.link(target, entry) }
            }
        }, confirmButton = { TextButton(onClick = { link.garages.link(target, null) }) { Text("Not in the list") } })
}

// The model as in "your <model>", or the driver's own name for it.
private val Garage.spoken get() = if (name.isBlank() && file.isNullOrEmpty()) "other vehicle" else title

private fun Garages.title() = if (check == CarCheck.Ask) "Is this your ${garage.spoken}?" else "This may not be your ${garage.spoken}"

private fun Garages.reason(link: AdapterLink): String {
    val result = check as? CarCheck.Different ?: return "The app cannot tell from what the car reports." +
        if (link.match?.known?.vehicleId == null) " It has no readable VIN, so it will be recognised by its other details." else ""
    val other = result.instead
    return when {
        other?.garage != null -> "The connected vehicle looks like your ${other.name}."
        other != null && other.entry?.id == garage.file -> "The connected vehicle looks like another ${other.name}."
        other != null -> "The connected vehicle looks like a ${other.name}."
        result.sure -> "Its VIN is different from the one remembered."
        else -> "It reports other details than the car remembered."
    }
}

// The question and its answers. Until it is answered, the car is treated as unknown.
@Composable
private fun CarAnswers(link: AdapterLink, enabled: Boolean, choose: () -> Unit) {
    val garages = link.garages
    val check = garages.check
    val name = garages.garage.spoken
    var certain by remember(check) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        if (certain) {
            Text("Remember this car as your $name?" + if (garages.garage.identity == null) "" else " It replaces the car remembered before.")
            Spacer(Modifier.height(8.dp))
            Button(garages::confirm, Modifier.fillMaxWidth(), enabled) { Text("Yes, remember it") }
            TextButton(onClick = { certain = false }) { Text("Back") }
            return@Column
        }
        Text(garages.reason(link))
        if (check is CarCheck.Different) Note("Trips are saved as Unassigned until you decide.")
        Spacer(Modifier.height(8.dp))
        val other = (check as? CarCheck.Different)?.instead
        if (other != null) Button({ garages.switchTo(other) }, Modifier.fillMaxWidth(), enabled) {
            Text(if (other.garage == null && other.entry?.id == garages.garage.file) "Add another ${other.name}" else "Switch to ${other.name}")
        }
        if (check == CarCheck.Ask) Button(garages::confirm, Modifier.fillMaxWidth(), enabled) { Text("Yes, it is") }
        else OutlinedButton({ certain = true }, Modifier.fillMaxWidth(), enabled) { Text("It is my $name") }
        if (other == null) OutlinedButton(choose, Modifier.fillMaxWidth(), enabled) { Text("Choose another vehicle") }
    }
}

// Covers the screen only when speed is known to be zero and nothing is being recorded.
@Composable
internal fun CarQuestion(link: AdapterLink, choose: () -> Unit) {
    val garages = link.garages
    if (!garages.unconfirmed || garages.postponed || !link.active || link.choiceLocked) return
    if (!link.stationaryForEdit(clock(), 4000)) return
    AlertDialog(onDismissRequest = garages::decideLater, title = { Text(garages.title()) },
        text = { CarAnswers(link, true, choose) },
        confirmButton = { TextButton(onClick = garages::decideLater) { Text("Decide later") } })
}

// The same question on the Vehicle screen, for a car whose speed is unknown or an answer that was postponed.
@Composable
internal fun ConnectedCar(link: AdapterLink, choose: () -> Unit) {
    val garages = link.garages
    val garage = garages.garage
    val remembered = garage.identity
    when (garages.check) {
        is CarCheck.Different, CarCheck.Ask -> {
            val moving = link.window.signals["010D"]?.let { it.status(clock(), 4000) == null && it.current.toDoubleOrNull() != 0.0 } == true
            SectionLabel("Not confirmed")
            Text(garages.title(), style = MaterialTheme.typography.titleMedium)
            CarAnswers(link, !link.choiceLocked && !moving, choose)
            if (moving) Note("Answer when parked.")
            else if (link.choiceLocked) Note("Answer after the recording or test.")
        }
        CarCheck.Unknown -> Note("Could not check the connected car. Its replies were incomplete or came from more than one ECU.")
        else -> if (remembered == null) Note("The app remembers your car when you first connect to it.")
            else if (remembered.vehicleId != null) Note("Recognised by its VIN, which is stored only in scrambled form.")
            else Note("Confirmed by you. This car reports no VIN, so another car of the same model can look identical.")
    }
}

// One line under the name on Home.
@Composable
internal fun CarMark(link: AdapterLink, open: () -> Unit) {
    val garages = link.garages
    val check = garages.check
    if (garages.unconfirmed) Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Not confirmed", Modifier.weight(1f), if (garages.mismatch) colors.error else colors.primary)
        ToolIcon(R.drawable.ic_chevron_right, "Answer", 19, colors.onSurfaceVariant)
    } else if (check is CarCheck.Match && check.changed) Note("Same car with changed software. Its vehicle file was matched again.")
}

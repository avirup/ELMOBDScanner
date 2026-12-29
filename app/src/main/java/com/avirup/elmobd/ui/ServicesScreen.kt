package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.NextService
import com.avirup.elmobd.vehicles.ServiceItem
import com.avirup.elmobd.vehicles.nextService
import java.time.LocalDate

@Composable
internal fun ServicesScreen(car: GarageCar, list: LazyListState, back: () -> Unit, open: (Int) -> Unit) {
    val garage = car.garage
    val money = rememberMoney()
    val today = LocalDate.now()
    val order = remember(garage) { garage.servicesByDate() }
    val next = garage.nextService(today)
    CardPage("Services", back, car.name, footer = { FooterAction("Add service", R.drawable.ic_plus) { open(-1) } }) {
        LazyColumn(Modifier.weight(1f), list, PaddingValues(bottom = 8.dp)) {
            item {
                if (next != null) NextCard(next, garage, today) else GlowCard {
                    Picture(R.drawable.ic_wrench, null, 32, MaterialTheme.colorScheme.primary)
                    Text(if (order.isEmpty()) "No services logged" else "No reminder set", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge)
                    Note(if (order.isEmpty()) "Add your last visit, and the app shows when the next one is due."
                        else "Open your last visit and turn on the service reminder.", Modifier.padding(top = 4.dp))
                }
            }
            if (order.isNotEmpty()) item {
                val paid = garage.services.mapNotNull { it.cost }
                CardTitle("Visits · ${order.size}", if (paid.isEmpty()) null else "${money.total(paid.sum())} in total")
            }
            items(order.size, key = { order[it] }) { row ->
                val visit = garage.services[order[row]]
                ListCard(row, order.size, { open(order[row]) }) {
                    Row {
                        Text(dateText(visit.date), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium.digits)
                        visit.cost?.let { Text(money.total(it), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium.digits) }
                    }
                    Note(kmText(visit.km))
                    if (visit.items.isNotEmpty()) Text(visit.summary, Modifier.padding(top = 4.dp, end = 8.dp), style = MaterialTheme.typography.bodySmall)
                    if (visit.notes.isNotBlank()) Note(visit.notes, Modifier.padding(top = 2.dp, end = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun NextCard(next: NextService, garage: Garage, today: LocalDate) = GlowCard {
    val color = next.color() ?: MaterialTheme.colorScheme.primary
    Row {
        Text("Next service", Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
        Picture(R.drawable.ic_wrench, null, 24, color)
    }
    Row(Modifier.padding(top = 2.dp)) {
        Text(next.left.first, Modifier.alignByBaseline(), color, style = MaterialTheme.typography.headlineLarge.digits)
        Text(next.left.second, Modifier.alignByBaseline().padding(start = 7.dp), style = MaterialTheme.typography.titleLarge)
    }
    Note((if (next.due) "Was due at " else "At ") + next.visit.limits, Modifier.padding(bottom = 10.dp))
    Bar(next.used, color)
    garage.reading?.let { Note("Odometer ${it.text(today)}", Modifier.padding(top = 6.dp)) }
}

private val distances = listOf(3_000, 5_000, 7_500, 10_000, 15_000, 20_000, 30_000)
private val times = listOf(3, 6, 9, 12, 18, 24, 36)

@Composable
internal fun ServiceForm(car: GarageCar, index: Int, back: () -> Unit, save: (Garage) -> Unit) {
    val garage = car.garage
    val old = garage.services.getOrNull(index)
    val today = LocalDate.now()
    val money = rememberMoney()
    // The last interval of this car is the best guess for the next one.
    val start = remember { (old ?: garage.reminder)?.takeIf { it.reminds }?.let(Interval::of)?.let { if (old == null) it.copy(fixed = null) else it }
        ?.takeIf { it.km != null || it.months != null || it.fixed != null } ?: Interval.usual }
    var date by rememberSaveable { mutableStateOf(old?.date ?: today.toString()) }
    var km by rememberSaveable { mutableStateOf((old?.km ?: garage.currentKm)?.toString().orEmpty()) }
    // Names, because Android can only save simple things.
    var ticked by rememberSaveable { mutableStateOf(old?.items.orEmpty().map { it.name }) }
    var notes by rememberSaveable { mutableStateOf(old?.notes.orEmpty()) }
    var cost by rememberSaveable { mutableStateOf(old?.cost?.typed().orEmpty()) }
    var remind by rememberSaveable { mutableStateOf(old?.reminds ?: true) }
    var every by rememberSaveable { mutableStateOf(start.km) }
    var months by rememberSaveable { mutableStateOf(start.months) }
    var fixed by rememberSaveable { mutableStateOf(start.fixed) }
    val input = ServiceInput(date, km, ticked.map(ServiceItem::valueOf).toSet(), notes, cost, remind, Interval(every, months, fixed))
    val check = ServiceCheck(garage, old, input, today)
    FormPage(if (old == null) "Add service" else "Edit service", car.name, back, if (old == null) "Save service" else "Save changes",
        check.saved?.let { { save(it) } }, old?.let { { save(garage.with(it, null)) } }) {
        var choosing by rememberSaveable { mutableStateOf(false) }
        val selected = ServiceItem.entries.filter { it.name in ticked }
        GlowCard {
            Text("Work done", style = MaterialTheme.typography.titleMedium)
            Field(if (selected.isEmpty()) "Describe the work" else "Additional notes (optional)", notes,
                Modifier.padding(top = 12.dp), lines = 2, longest = 500) { notes = it }
            if (selected.isNotEmpty()) Note(selected.joinToString { it.label }, Modifier.padding(top = 10.dp))
            TextButton({ choosing = true }, Modifier.fillMaxWidth()) {
                Text(if (selected.isEmpty()) "Or choose common tasks" else "Edit tasks (${selected.size})")
            }
        }
        if (choosing) {
            val options = input.taskOptions(car.file?.vehicle?.energy)
            TaskPicker(options, ticked, { choosing = false }) { ticked = it }
        }
        VisitPair { slot ->
            DateField("Date", date, slot) { date = it }
            Field("Odometer", km, slot, "km", error = check.kmError, keyboard = KeyboardType.Number, longest = 7) { km = it }
        }
        Field("Total paid (optional)", cost, unit = money.sign, error = check.costError, keyboard = KeyboardType.Decimal, longest = 10) { cost = it }
        PlainCard {
            Row(Modifier.fillMaxWidth().toggleable(remind, role = Role.Switch) { remind = it }.heightIn(min = 48.dp).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Service reminder", style = MaterialTheme.typography.titleSmall)
                    Text(check.reminder, color = if (check.reminderError != null) MaterialTheme.colorScheme.error else if (remind) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
                Switch(remind, onCheckedChange = null)
            }
            if (remind) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) {
                VisitPair { slot ->
                    // An interval from earlier stays in the list even if it is not a usual one.
                    ChoiceField("After", every?.let(::kmText) ?: "Any distance", listOf<Pair<Int?, String>>(null to "Any distance") +
                        (distances + listOfNotNull(every)).distinct().sorted().map { it to kmText(it) }, slot) { every = it }
                    ChoiceField("Or in", fixed?.let(::dateText) ?: months?.let { "$it months" } ?: "Any time", listOf<Pair<Int?, String>>(null to "Any time") +
                        (times + listOfNotNull(months)).distinct().sorted().map { it to "$it months" }, slot) { months = it; fixed = null }
                }
            }
        }
    }
}

@Composable
private fun TaskPicker(options: List<ServiceItem>, initial: List<String>, close: () -> Unit, onDone: (List<String>) -> Unit) {
    var draft by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = close, title = { Text("Common tasks") }, text = {
        LazyColumn(Modifier.heightIn(max = 400.dp)) {
            items(options.size) { index ->
                val item = options[index]
                Tick(item.label, item.name in draft, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { on ->
                    draft = if (on) draft + item.name else draft - item.name
                }
            }
        }
    }, confirmButton = {
        TextButton({ onDone(draft); close() }) { Text("Done") }
    }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

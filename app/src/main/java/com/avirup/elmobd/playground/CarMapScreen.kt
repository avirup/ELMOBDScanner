package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.MapReading
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.digits
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.ValuePlace

private const val FROM_FILE = "From the vehicle file. The car has not confirmed it."

// Everything one ECU offers. "live" is false for a car that is not connected, and "promoted" are findings that are Known.
@Composable
internal fun CarMapScreen(ecu: MapEcu, live: Boolean, promoted: List<Pair<ValuePlace, Meaning>> = emptyList(), back: () -> Unit) = CardPage(ecu.title, back, "Address ${ecu.address}") {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
        for (hint in ecu.hints(live)) Note(hint, Modifier.padding(horizontal = Layout.fine, vertical = Layout.fine))
        MapGroup("Standard readings", ecu.decoded) { ReadingRow(it, it.values.joinToString { value -> value.name }) }
        MapGroup("Without a formula", ecu.undecoded, "The car offers these, but the app cannot decode them yet.") {
            ReadingRow(it, "Reading %02X".format(it.request.item))
        }
        MapGroup("Blocks of the car maker", ecu.blocks) { BlockRow(it) }
        MapGroup("Found in the Playground", promoted, "You promoted these after their tests passed.") { (place, meaning) ->
            MapRow(meaning.name, listOfNotNull(place.title, meaning.formula), "Known")
        }
    }
}

@Composable
private fun <T> MapGroup(title: String, items: List<T>, note: String? = null, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    CardTitle(title, items.size.toString())
    PlainCard {
        note?.let {
            Note(it, Modifier.padding(Layout.inset))
            CardDivider()
        }
        items.forEachIndexed { index, item ->
            if (index > 0) CardDivider()
            row(item)
        }
    }
}

@Composable
private fun ReadingRow(reading: MapReading, name: String) =
    MapRow(name, listOfNotNull(FROM_FILE.takeIf { reading.source == Source.VehicleFile }), reading.request.wire)

@Composable
private fun BlockRow(block: MapBlock) = MapRow("Block ${block.request.wire}", block.notes, counted(block.bytes, "byte"))

@Composable
internal fun MapRow(name: String, notes: List<String>, right: String) =
    Row(Modifier.fillMaxWidth().heightIn(min = Layout.action).padding(horizontal = Layout.inset, vertical = Layout.related),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Layout.gap)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            for (note in notes) Note(note)
        }
        Text(right, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall.digits)
    }

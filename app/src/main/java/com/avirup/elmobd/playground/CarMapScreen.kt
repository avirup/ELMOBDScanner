package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.MapReading
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardFact
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.ScrollPage
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.whole
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.ValuePlace

private const val FROM_FILE = "From the vehicle file. The car has not confirmed it."

// Everything one ECU offers. "live" is false for a car that is not connected, and "promoted" are findings that are Known.
@Composable
internal fun CarMapScreen(ecu: MapEcu, live: Boolean, promoted: List<Pair<ValuePlace, Meaning>> = emptyList(), back: () -> Unit) = ScrollPage(ecu.title, back, "Address ${ecu.address}") {
    for (hint in ecu.hints(live)) Note(hint, Modifier.padding(horizontal = Layout.fine, vertical = Layout.fine))
    MapGroup("Standard readings", ecu.decoded) { ReadingRow(it, it.values.joinToString { value -> value.name }) }
    MapGroup("Without a formula", ecu.undecoded, "The car offers these, but the app cannot decode them yet.") {
        ReadingRow(it, "Reading %02X".format(it.request.item))
    }
    MapGroup("Blocks of the car maker", ecu.blocks) { BlockRow(it) }
    MapGroup("Found in the Playground", promoted, "You promoted these after their tests passed.") { (place, meaning) ->
        CardFact(meaning.name, listOfNotNull(place.title, meaning.formula), "Known")
    }
}

@Composable
private fun <T> MapGroup(title: String, items: List<T>, note: String? = null, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    CardTitle(title, whole(items.size))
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
    CardFact(name, listOfNotNull(FROM_FILE.takeIf { reading.source == Source.VehicleFile }), reading.request.wire)

@Composable
private fun BlockRow(block: MapBlock) = CardFact("Block ${block.request.wire}", block.notes, counted(block.bytes, "byte"))

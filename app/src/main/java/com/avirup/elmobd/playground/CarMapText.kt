package com.avirup.elmobd.playground

import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.standardOf
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.SearchEnd

internal fun counted(number: Int, word: String) = if (number == 1) "1 $word" else "$number ${word}s"

// The file's name for the ECU says more than its address.
internal val MapEcu.title get() = when {
    name != null -> "$name ECU"
    main -> "Main ECU"
    else -> "ECU $address"
}

internal val MapEcu.summary get() = listOfNotNull(
    if (readings.isEmpty()) "No standard readings" else counted(readings.size, "reading"),
    "${undecoded.size} without a formula".takeIf { undecoded.isNotEmpty() },
    counted(blocks.size, "block").takeIf { blocks.isNotEmpty() }).joinToString()

internal fun MapEcu.hints(live: Boolean) = listOfNotNull(
    "Saved from an earlier connection. This ECU has not answered yet.".takeIf { live && !answered },
    "The list is not complete. This ECU may offer more readings.".takeIf { !complete })

internal val MapBlock.notes get() = listOfNotNull(
    standardOf(request)?.let { "Repeats the standard reading %02X".format(it) },
    checked.takeIf { it.isNotEmpty() }?.joinToString { it.name },
    unchecked.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Not checked: ") { it.name })

internal val CarMap.totals get() = listOf(
    "Readings" to ecus.sumOf { it.decoded.size }, "No formula" to ecus.sumOf { it.undecoded.size },
    "Blocks" to ecus.sumOf { it.blocks.size }).map { (name, number) -> name to number.toString() }

// What the block scan knows about one service.
internal val BlockSearch.words get() = listOfNotNull(when (end) {
    SearchEnd.Complete -> "Finished"
    SearchEnd.NotOffered -> "This ECU does not have it"
    SearchEnd.Silent -> "No answer. That does not prove that there is nothing"
    null -> if (next == 0) "Not tried yet" else "Not finished"
}, "${counted(locked, "block")} could not be read".takeIf { locked > 0 })

internal fun left(ms: Long?) = when {
    ms == null -> "…"
    ms < 60_000 -> "under 1 min"
    else -> "${(ms + 30_000) / 60_000} min"
}

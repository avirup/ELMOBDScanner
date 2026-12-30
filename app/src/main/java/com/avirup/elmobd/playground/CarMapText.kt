package com.avirup.elmobd.playground

import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.standardOf
import com.avirup.elmobd.ui.whole
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.SearchEnd

internal fun counted(number: Int, word: String) = if (number == 1) "1 $word" else "${whole(number)} ${word}s"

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
    "Blocks" to ecus.sumOf { it.blocks.size }).map { (name, number) -> name to whole(number) }

// What the block scan knows about one service. "rest" is how many numbers were never tried, or null while that is counted.
internal fun BlockSearch.words(rest: Int?) = listOfNotNull(when {
    end == SearchEnd.NotOffered -> "This ECU does not have it"
    rest == 0 -> "Everything tried"
    end == SearchEnd.Complete -> "Quick search finished"
    end == SearchEnd.Silent -> "No answer. That does not prove that there is nothing"
    else -> if (tried.size == 0) "Not tried yet" else "Not finished"
}, rest?.takeIf { it > 0 && tried.size > 0 && end != SearchEnd.NotOffered }?.let { "${whole(it)} numbers not tried" },
    "${counted(locked.size, "block")} could not be read".takeIf { locked.size > 0 })

internal val BlockSearch.digits get() = if (service == 0x22) 4 else 2
// As it stands in the name of a block, without the service.
internal fun BlockSearch.number(id: Int) = "%0${digits}X".format(id)

// Where the driver wants to start. Empty is the first one, a whole block such as 221A40 works too, and null is no number.
internal fun startNumber(text: String, service: Int): Int? {
    val typed = text.trim().uppercase().removePrefix("0X")
    val digits = if (service == 0x22) 4 else 2
    val number = if (typed.length == digits + 2) typed.removePrefix("%02X".format(service)) else typed
    return if (number.isEmpty()) 0 else number.takeIf { it.length <= digits && it.all { one -> one in '0'..'9' || one in 'A'..'F' } }?.toInt(16)
}

internal fun left(ms: Long?): String {
    if (ms == null) return "…"
    val minutes = (ms + 30_000) / 60_000
    return if (ms < 60_000) "under 1 min" else if (minutes < 90) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

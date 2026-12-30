package com.avirup.elmobd.playground

import com.avirup.elmobd.engine.Behaviour
import com.avirup.elmobd.engine.Changes
import com.avirup.elmobd.engine.Follows
import com.avirup.elmobd.engine.Formula
import com.avirup.elmobd.engine.HiddenResult
import com.avirup.elmobd.engine.HiddenValue
import com.avirup.elmobd.engine.ValueProfile
import com.avirup.elmobd.ui.plain
import com.avirup.elmobd.vehicles.ValuePlace
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

// Bytes count from 0 and bits from the highest one, as in a vehicle file.
internal val ValuePlace.title get() = when {
    width == 1 -> "Block $wire, byte $byte, bit ${bit % 8}"
    width <= 8 -> "Block $wire, byte $byte"
    else -> "Block $wire, bytes $byte–${(bit + width - 1) / 8}"
}

internal fun short(number: Double, locale: Locale = Locale.getDefault()): String =
    BigDecimal(number).setScale(if (abs(number) >= 100) 0 else if (abs(number) >= 1) 2 else 4, RoundingMode.HALF_UP).plain(locale)

internal fun Formula.text(locale: Locale = Locale.getDefault()): String {
    val scaled = if (factor == 1.0) "raw" else "raw × ${short(factor, locale)}"
    return if (offset == 0.0) scaled else "$scaled ${if (offset < 0) "−" else "+"} ${short(abs(offset), locale)}"
}

// The groups of the list, in this order.
internal enum class ValueGroup(val title: String) {
    Follows("Follows a known reading"), OnOff("On or off"), Steps("Steps"), Smooth("Moves smoothly"), Counter("Counts up"), Irregular("Changes irregularly")
}

internal val ValueProfile.group get() = if (follows.isNotEmpty()) ValueGroup.Follows else when (value.behaviour) {
    Behaviour.OnOff -> ValueGroup.OnOff
    Behaviour.Steps -> ValueGroup.Steps
    Behaviour.Smooth -> ValueGroup.Smooth
    Behaviour.Counter -> ValueGroup.Counter
    Behaviour.Irregular -> ValueGroup.Irregular
}

internal val Behaviour.words get() = when (this) {
    Behaviour.OnOff -> "On or off"
    Behaviour.Steps -> "Steps"
    Behaviour.Smooth -> "Smooth"
    Behaviour.Counter -> "Counter"
    Behaviour.Irregular -> "Irregular"
}

internal val ValueProfile.summary: String get() {
    val range = "${short(value.low)} to ${short(value.high)}"
    val closest = follows.firstOrNull() ?: return listOfNotNull(range, changes.words).joinToString(" · ")
    return "${closest.known.measurement.name}${if (closest.drift) ", weak" else ""} · $range raw"
}

internal val Changes?.words get() = when (this) {
    Changes.Standing -> "only while standing"
    Changes.Moving -> "only while moving"
    Changes.Both, null -> null
}

internal fun Follows.words(locale: Locale = Locale.getDefault()): List<String> {
    val unit = known.measurement.unit.orEmpty()
    return listOfNotNull(formula.text(locale), "Usual difference ${short(error, locale)} $unit".trim(),
        "${short(abs(delayMs) / 1000.0, locale)} s ${if (delayMs > 0) "later" else "earlier"} than the reading".takeIf { delayMs != 0L },
        "Both only drifted, so this proves little".takeIf { drift })
}

internal fun HiddenValue.words() = when (result) {
    HiddenResult.Found -> listOfNotNull(place.title, follows?.formula?.text())
    HiddenResult.OtherPlace -> listOfNotNull("Expected ${place.title.lowercase()}", found?.let { "Found ${it.title.lowercase()}" })
    HiddenResult.NotFound -> listOf("Expected ${place.title.lowercase()}", "No value follows this reading")
    HiddenResult.NotTested -> listOf("Not recorded, or it hardly changed")
}

internal val HiddenResult.label get() = when (this) {
    HiddenResult.Found -> "Found"
    HiddenResult.OtherPlace -> "Wrong place"
    HiddenResult.NotFound -> "Not found"
    HiddenResult.NotTested -> "Not tested"
}

internal fun verdict(values: List<HiddenValue>): String {
    val missing = values.count { it.result == HiddenResult.NotTested }
    return when {
        values.isEmpty() -> "This car gives no answers to compare with yet. Look for blocks first, or use Check the whole loop, which works on every car."
        values.all { it.result == HiddenResult.Found } -> "Passed. Every value is at the right place."
        values.any { it.result == HiddenResult.OtherPlace || it.result == HiddenResult.NotFound } -> "Not passed. The method has to be improved first."
        else -> "Not finished. $missing of ${values.size} still need a recording in which they change, such as a drive."
    }
}

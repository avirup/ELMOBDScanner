package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.engine.Gear
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.ui.readingText
import com.avirup.elmobd.vehicles.GaugeLimits
import java.util.Locale

internal const val DASH = "—"

// The latest state of a value that this car offers.
internal class Seen(val sample: Evidence<MeasuredValue>, val stale: Boolean, val pace: Pace)

// Everything a face needs. The faces only draw, so every decision is here.
internal data class TileState(
    val id: String, val label: String, val text: String, val unit: String?,
    // Why there is no value. It takes the place of the label.
    val reason: String?,
    // The number stays and is dimmed. Needle, bar and lit segments cannot show their age, so they disappear.
    val old: Boolean,
    // For needle and bar. Null when there is no current number.
    val value: Double?,
    val face: Face, val scale: GaugeScale
) {
    val title get() = reason ?: label
    val spoken get() = listOfNotNull(label, if (reason != null) reason else if (text == DASH) "no value" else "$text ${unit.orEmpty()}".trim(),
        if (old) "old value" else null).joinToString(", ")
}

// "seen" is null when the car does not offer this value, or none is connected.
internal fun tileState(tile: Tile, measurement: Measurement?, seen: Seen?, limits: GaugeLimits = GaugeLimits(),
                       locale: Locale = Locale.getDefault()): TileState {
    val label = shortLabel(tile.id, measurement)
    // Only numbers can have a needle, a bar or a line.
    val face = if (measurement?.unit != null) tile.face else Face.Number
    val scale = GaugeScale.of(tile.id, measurement, limits)
    if (seen == null || measurement == null) return TileState(tile.id, label, DASH, measurement?.unit, null, false, null, face, scale)
    val shown = readingText(measurement, seen.sample, seen.stale, seen.pace, locale)
    if (!shown.isValue) return TileState(tile.id, label, DASH, measurement.unit, shown.text, false, null, face, scale)
    val number = ((seen.sample as? Evidence.Known)?.value as? MeasuredValue.Number)?.value
    return TileState(tile.id, label, shown.text, shown.unit, null, shown.old, number.takeUnless { shown.old }, face, scale)
}

internal fun gearState(tile: Tile, gear: Gear): TileState {
    val reason = if (gear.label == null && gear.learning) "Learning gears" else null
    return TileState(tile.id, shortLabel(tile.id, null), gear.label ?: DASH, null, reason, false, null, Face.Number, GaugeScale(0.0, 1.0))
}

// Names of states can be long. They are broken between words, so they stay readable.
internal fun lines(text: String, most: Int = 3): List<String> {
    if (text.length <= 12) return listOf(text)
    val longest = maxOf(12, (text.length + most - 1) / most + 3)
    val lines = mutableListOf("")
    for (word in text.split(' ')) {
        val longer = if (lines.last().isEmpty()) word else "${lines.last()} $word"
        if (longer.length <= longest || lines.last().isEmpty() || lines.size == most) lines[lines.lastIndex] = longer else lines += word
    }
    return lines
}

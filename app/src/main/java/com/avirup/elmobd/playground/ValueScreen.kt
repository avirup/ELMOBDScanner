package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.dashboard.Trace
import com.avirup.elmobd.engine.HistoryPoint
import com.avirup.elmobd.engine.Moments
import com.avirup.elmobd.engine.ValueProfile
import com.avirup.elmobd.engine.measurement
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.InfoRow
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.TrendChart
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.FoundValue
import kotlin.time.Duration.Companion.milliseconds

private const val LONGEST = 5

// The line of the newest recording, at most its last minutes. The minutes come with it.
internal fun recordedTrace(moments: Moments, values: DoubleArray, end: Long, factor: Double = 1.0, offset: Double = 0.0): Pair<Trace, Int> {
    val shown = (0 until moments.size).filter { end - moments.at[it] in 0..LONGEST * 60_000L }
    val points = shown.map { HistoryPoint(moments.at[it].milliseconds, values[it] * factor + offset, it > 0 && moments.run[it] == moments.run[it - 1]) }
    val span = if (shown.isEmpty()) 0 else end - moments.at[shown.first()]
    return Trace(points, end.milliseconds) to ((span + 59_999) / 60_000).toInt().coerceIn(1, LONGEST)
}

// "found" holds the meanings that were suggested for this value.
@Composable
internal fun ValueScreen(profile: ValueProfile, found: FoundValue? = null, back: () -> Unit) {
    val value = profile.value
    val closest = profile.follows.firstOrNull()
    val end = value.moments.at.last()
    CardPage(value.place.title, back, "ECU ${value.place.ecu}") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            val guess = remember(profile) { value.place.measurement(value.place.title, closest?.formula, closest?.known?.measurement?.unit) }
            val line = remember(profile) { recordedTrace(value.moments, value.values, end, closest?.formula?.factor ?: 1.0, closest?.formula?.offset ?: 0.0) }
            RecordedLine(if (closest == null) "Raw value" else "Value with the formula, ${closest.known.measurement.unit}", guess, line)
            if (closest != null) {
                val known = remember(profile) { recordedTrace(closest.known.moments, closest.known.values, end) }
                CardTitle("Closest known reading")
                RecordedLine("${closest.known.measurement.name}, ${closest.known.measurement.unit}", closest.known.measurement, known)
                CardTitle("Follows", profile.follows.size.toString())
                PlainCard {
                    profile.follows.forEachIndexed { index, match ->
                        if (index > 0) CardDivider()
                        MapRow(match.known.measurement.name, match.words(), if (match.drift) "Weak" else "")
                    }
                }
                Note("This is a comparison, not a meaning. Several values can follow the same reading.", Modifier.padding(horizontal = Layout.fine, vertical = Layout.gap))
            }
            if (found != null) {
                CardTitle("Meanings", found.meanings.size.toString())
                PlainCard {
                    found.ranked().forEachIndexed { index, (meaning, score) ->
                        if (index > 0) CardDivider()
                        MapRow(meaning.name, listOfNotNull(meaning.formula, score.next?.let { "Next: ${it.replaceFirstChar(Char::lowercase)}" }), score.text)
                    }
                }
            }
            CardTitle("What it does")
            PlainCard {
                Column(Modifier.padding(horizontal = Layout.inset)) {
                    InfoRow("Behaviour", value.behaviour.words)
                    InfoRow("Range", "${short(value.low)} to ${short(value.high)} raw")
                    InfoRow("Changes", "${short(profile.changesPerMinute)} a minute")
                    profile.changes.words?.let { InfoRow("When", it.replaceFirstChar(Char::uppercase)) }
                    if (profile.neighbours > 1) InfoRow("Side by side", "${profile.neighbours} similar values")
                    if (value.places.size > 1) InfoRow("Always equal", value.places.drop(1).joinToString("\n") { it.title })
                }
            }
        }
    }
}

@Composable
internal fun RecordedLine(title: String, measurement: Measurement, line: Pair<Trace, Int>) = GlowCard {
    Text(title, style = MaterialTheme.typography.titleSmall)
    TrendChart(measurement, line.first, line.second, "${line.second} min before", "End")
}

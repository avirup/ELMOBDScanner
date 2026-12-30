package com.avirup.elmobd.ui

import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.engine.Pace
import java.util.Locale
import kotlin.math.abs

// How one live value is shown. "old" is dimmed. Without a value, "text" says why, and never looks like a number.
data class ReadingText(val text: String, val unit: String? = null, val note: String? = null, val old: Boolean = false, val isValue: Boolean = true)

// A null sample means that it has not been asked yet.
fun readingText(measurement: Measurement, sample: Evidence<MeasuredValue>?, stale: Boolean, pace: Pace, locale: Locale = Locale.getDefault(),
                grouped: Boolean = false): ReadingText {
    val note = when (pace) {
        Pace.Normal -> null
        Pace.Slow -> "No answer lately, so asked less often"
        Pace.Stopped -> "The car refuses this reading"
    }
    fun missing(text: String) = ReadingText(text, note = note, isValue = false)
    return when (sample) {
        null, Evidence.NotAsked -> missing(if (pace == Pace.Stopped) "Not available" else "Waiting")
        is Evidence.NotAnswered -> missing("No answer")
        Evidence.Invalid -> missing("Unreadable reply")
        is Evidence.Unsupported -> missing("Not available")
        is Evidence.Known -> when (val value = sample.value) {
            is MeasuredValue.Number -> ReadingText(numberText(value, measurement, locale, grouped), measurement.unit, note, stale)
            is MeasuredValue.Code -> ReadingText(value.label ?: "Code ${value.code}", note = note, old = stale)
            is MeasuredValue.Flags -> ReadingText(value.set.joinToString().ifEmpty { "None" }, note = note, old = stale)
            MeasuredValue.NotAvailable -> missing("Not available")
        }
    }
}

// As many decimals as the sensor can tell apart. Large ranges such as engine speed need none.
internal fun numberText(number: MeasuredValue.Number, measurement: Measurement, locale: Locale = Locale.getDefault(),
                        grouped: Boolean = false): String {
    val value = number.value
    val step = abs(measurement.factor / measurement.divisor)
    val range = step * (1L shl measurement.width)
    val decimals = if (step >= 1 || range >= 10_000) 0 else if (step >= 0.1) 1 else 2
    val text = (if (grouped) "%,.${decimals}f" else "%.${decimals}f").format(locale, value)
    // A tiny negative value must not become "-0".
    return if (text.none { it.digitToIntOrNull() in 1..9 }) "%.${decimals}f".format(locale, 0.0) else text
}

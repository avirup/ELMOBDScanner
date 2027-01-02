package com.avirup.elmobd.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// Dates and times the way the phone's language, region and 12 or 24-hour switch want them. "best" turns the wanted
// parts, such as "yMMMd", into a pattern. Android supplies it, because java.time does not promise to follow the switch.
internal class PhoneFormats(private val hours24: Boolean, private val locale: Locale, private val best: (String) -> String) {
    private val shapes = HashMap<String, SimpleDateFormat>()

    // Synchronized because a SimpleDateFormat must not be shared between threads.
    @Synchronized
    private fun show(at: Long, zone: ZoneId, parts: String, change: ((String) -> String)? = null): String {
        val shape = shapes.getOrPut(if (change == null) parts else "$parts changed") {
            SimpleDateFormat(best(parts).let { change?.invoke(it) ?: it }, locale)
        }
        shape.timeZone = TimeZone.getTimeZone(zone)
        // Android may put a narrow space before "pm", which nobody can type into the trip search.
        return shape.format(Date(at)).replace('\u202F', ' ')
    }

    fun time(at: Long, zone: ZoneId) = show(at, zone, if (hours24) "Hm" else "hm")
    // Without "pm", like the clock in the phone's own bar.
    fun clock(at: Long, zone: ZoneId) = if (hours24) time(at, zone) else show(at, zone, "hm") { withoutHalf(it) }
    fun month(at: Long, zone: ZoneId) = show(at, zone, "yMMMM")
    fun date(date: LocalDate, year: Boolean = true) =
        show(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), ZoneOffset.UTC, if (year) "yMMMd" else "MMMd")
}

// Takes the half of the day out of a pattern. Letters between quotes are words of the language and stay.
private val half = Regex("""[\s\u00A0\u202F]*[abB]+[\s\u00A0\u202F]*(?=(?:[^']*'[^']*')*[^']*$)""")
internal fun withoutHalf(pattern: String) = half.replace(pattern, "")

// Only for tests, which run without Android.
internal val plainPatterns = mapOf("Hm" to "HH:mm", "hm" to "h:mm a", "yMMMM" to "MMMM yyyy", "yMMMd" to "d MMM yyyy", "MMMd" to "d MMM")

// State, so that an open page is written again when the driver comes back from the phone's settings.
internal var phoneFormats by mutableStateOf(PhoneFormats(false, Locale.ENGLISH) { plainPatterns.getValue(it) })
    private set

internal fun readPhoneFormats(context: Context) {
    val locale = Locale.getDefault()
    phoneFormats = PhoneFormats(DateFormat.is24HourFormat(context), locale) { DateFormat.getBestDateTimePattern(locale, it) }
}

// Every decimal that matters, with the phone's decimal mark. No grouping, because it is also edited.
internal fun BigDecimal.plain(locale: Locale = Locale.getDefault()): String = if (signum() == 0) "0" else
    stripTrailingZeros().toPlainString().replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)

internal fun whole(number: Int) = whole(number.toLong())
internal fun whole(number: Long, locale: Locale = Locale.getDefault()): String =
    NumberFormat.getIntegerInstance(locale).format(number)

// Fixed precision for displayed measurements. Keep editing and file formats separate.
internal fun Double.fixed(decimals: Int, locale: Locale = Locale.getDefault(), grouped: Boolean = false): String {
    val pattern = if (grouped) "%,.${decimals}f" else "%.${decimals}f"
    val text = pattern.format(locale, this)
    // Tiny negative readings should not appear as negative zero.
    return if (text.startsWith('-') && isFinite() && text.none { it.digitToIntOrNull() in 1..9 })
        pattern.format(locale, 0.0) else text
}

internal fun litresText(litres: Double, decimals: Int = 2) = "${litres.fixed(decimals)} L"

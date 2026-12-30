package com.avirup.elmobd.ui

import android.content.Context
import android.telephony.TelephonyManager
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.NextService
import com.avirup.elmobd.vehicles.Odometer
import com.avirup.elmobd.vehicles.Service
import com.avirup.elmobd.vehicles.Tank
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

// Amounts are stored without a currency. Without a known country they are shown as plain numbers.
internal class Money(country: String?, private val locale: Locale = Locale.getDefault()) {
    private val currency = country?.takeIf { it.length == 2 }?.let { runCatching { Currency.getInstance(Locale("", it.uppercase(Locale.ROOT))) }.getOrNull() }
    // The short sign of the country itself, where the phone's language would write a code.
    val sign = currency?.getSymbol(Locale("en", country.orEmpty().uppercase(Locale.ROOT))).orEmpty()

    // A whole amount needs no decimals.
    fun total(value: Double) = if (value % 1 == 0.0) show(value, 0) else rate(value)
    fun rate(value: Double) = show(value, 2)
    private fun show(value: Double, digits: Int) = sign + NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = digits
        maximumFractionDigits = digits
    }.format(value)

    companion object {
        // The SIM names the home country even when the phone's language belongs to another one. Neither needs a permission.
        fun of(context: Context): Money {
            val phone = context.getSystemService(TelephonyManager::class.java)
            return Money(listOf(phone?.simCountryIso, phone?.networkCountryIso, Locale.getDefault().country).firstOrNull { !it.isNullOrBlank() })
        }
    }
}

internal fun dateText(date: String): String = phoneFormats.date(LocalDate.parse(date))

// Without the year while it is this one.
internal fun shortDate(date: String, today: LocalDate): String =
    LocalDate.parse(date).let { phoneFormats.date(it, year = it.year != today.year) }

internal fun kmText(km: Int) = "${whole(km)} km"
internal fun Odometer.text(today: LocalDate) = kmText(km) + (date?.let { " on ${shortDate(it, today)}" } ?: "")
internal fun economy(kmPerLitre: Double): String = kmPerLitre.fixed(1)

internal fun recentDate(date: String, today: LocalDate) = if (date == today.toString()) "Today" else shortDate(date, today)

// The time matters only on the same day.
internal fun seen(at: Long?, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (at == null) return "Not seen yet"
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    return "Last seen " + if (date == today) dayAndTime(at, now, zone).replaceFirstChar(Char::lowercase) else shortDate(date.toString(), today)
}

// Number and unit apart, because the number is shown large.
internal val NextService.left: Pair<String, String> get() {
    val byKm = distanceDecides && kmLeft != null
    val left = (if (byKm) kmLeft else daysLeft) ?: 0
    val unit = if (byKm) "km" else if (abs(left) == 1) "day" else "days"
    return if (left == 0) "Due" to if (byKm) "now" else "today"
        else whole(abs(left)) to unit + if (left < 0) " overdue" else " left"
}

internal val Service.limits get() = listOfNotNull(nextKm?.let(::kmText), nextDate?.let(::dateText)).joinToString(" or ")

internal val Service.summary get() = items.joinToString { it.label.lowercase() }.replaceFirstChar(Char::uppercase)

internal fun List<Tank>.averageEconomy() = takeIf { it.isNotEmpty() }?.let { all -> all.sumOf { it.distance } / all.sumOf { it.litres } }

// What is still needed for the first economy. One full tank starts it, the next one completes it.
internal fun Garage.economyNeeds() = if (fills.any { it.full }) "1 more full tank" else "2 full tanks"

// The newest first.
internal val Garage.latestFill get() = fills.maxByOrNull { it.km }
internal fun Garage.fillsByDate() = fills.indices.sortedWith(compareByDescending<Int> { fills[it].km }.thenByDescending { fills[it].date })
internal fun Garage.servicesByDate() = services.indices.sortedWith(compareByDescending<Int> { services[it].date }.thenByDescending { services[it].km })

internal fun CarStatus.lastContact(at: Long?) = if (this == CarStatus.Connected) "Last seen just now" else seen(at)

internal fun Odometer?.updateLabel() = when {
    this == null -> "No reading yet"
    else -> date?.let { "Last updated ${dateText(it)}" } ?: "Update date unknown"
}

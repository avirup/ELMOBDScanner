package com.avirup.elmobd.ui

import com.avirup.elmobd.vehicles.Energy
import com.avirup.elmobd.vehicles.Fill
import com.avirup.elmobd.vehicles.FuelModel
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.Service
import com.avirup.elmobd.vehicles.ServiceItem
import com.avirup.elmobd.vehicles.inOrder
import java.text.DecimalFormatSymbols
import java.time.LocalDate

// What the driver typed, and what it means. An error is shown at its own field. An empty field is only not finished.
internal fun String.number() = readable().toDoubleOrNull()?.takeIf { it.isFinite() }
internal fun String.distance() = readable().toIntOrNull()?.takeIf { it >= 0 }

// Thousands apart, also in the Indian way, as in 1,20,000. Always the same sign between the groups.
private val grouped = Regex("-?[1-9][0-9]{0,2}([.,'\u2019\u066C \u00A0\u202F])(?:[0-9]{2,3}\\1)*[0-9]{3}")

// "1,200" is 1200 or 1.2, depending on the phone's region. "21,4" can only be a decimal, and some keyboards have
// only one of the two signs. Digits may come from any script.
private fun String.readable(): String {
    val mark = DecimalFormatSymbols.getInstance().decimalSeparator
    val text = trim().map { if (it == '\u066B') mark else it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
    val whole = text.substringBefore(mark)
    val left = if (grouped.matches(whole)) whole.filter { it == '-' || it in '0'..'9' } else whole.replace(',', '.')
    return if (mark in text) left + "." + text.substringAfter(mark) else left
}

internal fun Double.typed(): String = toBigDecimal().plain()
private fun wrong(text: String, valid: Boolean, message: String) = if (text.isBlank() || valid) null else message
private fun costError(cost: String) = wrong(cost, cost.number().let { it != null && it >= 0 }, "Check the amount")

internal data class FillInput(val date: String, val km: String, val litres: String, val cost: String, val full: Boolean,
                              val fuel: String, val station: String, val notes: String)

internal fun FillInput.detailsSummary() = listOf(fuel.trim(), station.trim(), if (notes.isBlank()) "" else "Note added")
    .filter { it.isNotEmpty() }.joinToString(" · ").ifBlank { "Optional details" }

internal class FillCheck(garage: Garage, old: Fill?, input: FillInput, today: LocalDate) {
    private val others = if (old == null) garage.fills else garage.fills - old
    private val km = input.km.distance()
    private val litres = input.litres.number()?.takeIf { it > 0 }
    private val cost = input.cost.number()
    val kmError = wrong(input.km, km != null, "Whole kilometres")
        ?: others.find { it.km == km }?.let { "Used on ${shortDate(it.date, today)}" }
    val litresError = wrong(input.litres, litres != null, "Check the litres")
    val costError = costError(input.cost)
    val pricePerLitre = if (cost != null && cost > 0 && litres != null) cost / litres else null
    // Null as long as something is missing or wrong.
    val fill = if (km == null || litres == null || kmError != null || costError != null || input.date > today.toString()) null
        else Fill(input.date, km, litres, cost, input.full, input.fuel.trim(), input.station.trim(), input.notes.trim())
    val saved = fill?.let { garage.copy(fills = others + it) }
}

// The date of a reminder is kept as months, or as it is when it does not fit whole months.
internal data class Interval(val km: Int?, val months: Int?, val fixed: String? = null) {
    fun date(from: String) = fixed ?: months?.let { LocalDate.parse(from).plusMonths(it.toLong()).toString() }

    companion object {
        val usual = Interval(5000, 6)
        fun of(service: Service): Interval {
            val from = LocalDate.parse(service.date)
            val months = (1..120).find { from.plusMonths(it.toLong()).toString() == service.nextDate }
            return Interval(service.nextKm?.minus(service.km), months, service.nextDate.takeIf { months == null })
        }
    }
}

internal data class ServiceInput(val date: String, val km: String, val items: Set<ServiceItem>, val notes: String, val cost: String,
                                 val remind: Boolean, val interval: Interval)

// Keep previously logged work editable even if the chosen vehicle file changes.
internal fun ServiceInput.taskOptions(energy: Energy?) = ServiceItem.entries.filter { it.fits(energy) || it in items }

internal class ServiceCheck(garage: Garage, old: Service?, input: ServiceInput, today: LocalDate) {
    private val km = input.km.distance()
    private val nextKm = if (input.remind) input.interval.km?.let { step -> km?.takeIf { it <= Int.MAX_VALUE - step }?.plus(step) } else null
    private val nextDate = if (input.remind) input.interval.date(input.date) else null
    private val running = (if (old == null) garage else garage.with(old, null)).reminder
    val kmError = wrong(input.km, km != null, "Whole kilometres")
    val costError = costError(input.cost)
    val reminderError = if (!input.remind) null else if (nextKm == null && nextDate == null && km != null) "Choose a distance or a time"
        else if (nextDate != null && nextDate <= input.date) "The reminder must follow the service" else null
    val service = if (km == null || costError != null || reminderError != null || input.date > today.toString() ||
        input.items.isEmpty() && input.notes.isBlank()) null
        // In the order of the list, whatever was ticked first.
        else Service(input.date, km = km, nextKm = nextKm, cost = input.cost.number(), nextDate = nextDate, notes = input.notes.trim(),
            items = ServiceItem.entries.filter { it in input.items })
    val saved = service?.let { garage.with(old, it) }
    val replacesReminder = running != null && service?.reminds == true && saved?.reminder === service

    // What the switch does, in words.
    val reminder: String = when {
        reminderError != null -> reminderError
        !input.remind -> running?.let { "Keeps the one at ${it.limits}" } ?: "No reminder"
        km == null -> "Enter the odometer to see the next service"
        running != null && listOf(Service(input.date, km = km, nextKm = null, cost = null), running).inOrder().last() === running ->
            "A later visit already sets it, at ${running.limits}"
        else -> "Next at " + Service(input.date, km = km, nextKm = nextKm, cost = null, nextDate = nextDate).limits
    }
}

internal class OdometerCheck(garage: Garage, registration: String, km: String, today: LocalDate) {
    private val value = km.distance()
    private val logged = garage.copy(odometer = null).currentKm
    val error = wrong(km, value != null, "Whole kilometres")
        ?: if (value != null && logged != null && value < logged) "A fill-up or service already has ${kmText(logged)}" else null
    val saved = if (error != null) null else garage.copy(registration = registration.trim()).let {
        when (value) {
            garage.currentKm -> it
            null, logged -> it.copy(odometer = null, odometerDate = null)
            else -> it.copy(odometer = value, odometerDate = today.toString())
        }
    }
}

internal fun String.rangeError(range: ClosedFloatingPointRange<Double>): String? =
    if (number()?.let { it in range } == true) null else "Enter ${range.start.typed()} to ${range.endInclusive.typed()}"

internal fun fuelModel(cc: String, efficiency: String, air: String, density: String, correction: String) = runCatching {
    FuelModel(requireNotNull(cc.distance()), requireNotNull(efficiency.number()), requireNotNull(air.number()),
        requireNotNull(density.number()), requireNotNull(correction.number()))
}.getOrNull()

package com.avirup.elmobd.vehicles

import kotlinx.serialization.Serializable
import java.time.LocalDate

@Serializable
data class Fill(val date: String, val km: Int, val litres: Double, val cost: Double?, val full: Boolean,
                val fuel: String = "", val station: String = "", val notes: String = "") {
    val pricePerLitre get() = cost?.div(litres)
}

@Serializable
data class Service(val date: String, val work: String, val km: Int, val nextKm: Int?, val cost: Double?,
                   val nextDate: String? = null, val notes: String = "") {
    fun due(current: Int?, today: LocalDate) =
        (nextKm != null && current != null && current >= nextKm) ||
            (nextDate != null && nextDate <= today.toString())
}

@Serializable
data class FuelModel(val displacementCc: Int, val efficiencyPercent: Double, val airFuelRatio: Double,
                     val gramsPerLitre: Double, val correction: Double) {
    init {
        require(displacementCc in 1..100000 && efficiencyPercent in 1.0..300.0 &&
            airFuelRatio in 1.0..100.0 && gramsPerLitre in 100.0..2000.0 && correction in 0.1..10.0)
    }

    // Four-stroke intake volume and ideal gas density. No enrichment or fuel cut model.
    fun litresPerHour(rpm: Double, kPa: Double, celsius: Double): Double =
        rpm * 30 * displacementCc / 1e6 * (efficiencyPercent / 100) *
            (kPa * 1000 / (287.05 * (celsius + 273.15))) * 1000 / airFuelRatio / gramsPerLitre * correction
}

data class Tank(val end: Fill, val distance: Int, val litres: Double, val cost: Double?) {
    val kmPerLitre get() = distance / litres
}

@Serializable
data class Garage(
    val registration: String = "",
    val odometer: Int? = null,
    val model: FuelModel? = null,
    val fills: List<Fill> = emptyList(),
    val services: List<Service> = emptyList()
) {
    val currentKm get() = listOfNotNull(odometer, fills.maxOfOrNull { it.km }, services.maxOfOrNull { it.km }).maxOrNull()

    fun reminders() = services.asReversed().sortedWith(compareByDescending<Service> { it.km }.thenByDescending { it.date })
        .distinctBy { it.work.trim().lowercase() }.filter { it.nextKm != null || it.nextDate != null }

    // The opening fill establishes a level. Only subsequent purchases replace fuel used.
    fun tanks(): List<Tank> = buildList {
        var start: Int? = null
        var litres = 0.0
        var cost: Double? = 0.0
        for (fill in fills.sortedBy { it.km }) {
            litres += fill.litres
            cost = fill.cost?.let { cost?.plus(it) }
            if (fill.full) {
                val from = start
                if (from != null && fill.km > from) add(Tank(fill, fill.km - from, litres, cost))
                start = fill.km
                litres = 0.0
                cost = 0.0
            }
        }
    }
}

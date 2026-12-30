package com.avirup.elmobd.vehicles

import kotlinx.serialization.Serializable

@Serializable
data class Fill(val date: String, val km: Int, val litres: Double, val cost: Double?, val full: Boolean,
                val fuel: String = "", val station: String = "", val notes: String = "") {
    val pricePerLitre get() = cost?.div(litres)
}

@Serializable
data class FuelModel(val displacementCc: Int, val efficiencyPercent: Double, val airFuelRatio: Double,
                     val gramsPerLitre: Double, val correction: Double) {
    companion object {
        val displacementRange = 1..100000
        val efficiencyRange = 1.0..300.0
        val airFuelRange = 1.0..100.0
        val densityRange = 100.0..2000.0
        val correctionRange = 0.1..10.0
    }

    init {
        require(displacementCc in displacementRange && efficiencyPercent in efficiencyRange &&
            airFuelRatio in airFuelRange && gramsPerLitre in densityRange && correction in correctionRange)
    }

    // Four-stroke intake volume and ideal gas density. No enrichment or fuel cut model.
    fun litresPerHour(rpm: Double, kPa: Double, celsius: Double): Double =
        rpm * 30 * displacementCc / 1e6 * (efficiencyPercent / 100) *
            (kPa * 1000 / (287.05 * (celsius + 273.15))) * 1000 / airFuelRatio / gramsPerLitre * correction
}

data class Tank(val end: Fill, val distance: Int, val litres: Double, val cost: Double?) {
    val kmPerLitre get() = distance / litres
}

// "date" is null when it is not known.
data class Odometer(val km: Int, val date: String?)

@Serializable
data class Garage(
    val registration: String = "",
    val odometer: Int? = null,
    val model: FuelModel? = null,
    val fills: List<Fill> = emptyList(),
    val services: List<Service> = emptyList(),
    // When the driver entered the odometer. Unknown in formats 4 to 6.
    val odometerDate: String? = null
) {
    // The highest reading entered anywhere. Of equal ones, the latest that has a date.
    val reading get() = (fills.map { Odometer(it.km, it.date) } + services.map { Odometer(it.km, it.date) } +
        listOfNotNull(odometer?.let { Odometer(it, odometerDate) })).maxWithOrNull(compareBy({ it.km }, { it.date.orEmpty() }))
    val currentKm get() = reading?.km

    // The one reminder of this car. The latest visit that sets one decides.
    val reminder get() = services.filter { it.reminds }.inOrder().lastOrNull()

    // Replaces one visit, or adds or removes one with null. An older reminder does not come back later.
    fun with(old: Service?, new: Service?) =
        copy(services = (if (old == null) services else services - old) + listOfNotNull(new)).withOneReminder()

    private fun withOneReminder(): Garage {
        val keep = reminder
        return copy(services = services.map { if (it === keep || !it.reminds) it else it.copy(nextKm = null, nextDate = null) })
    }

    // Formats 4 to 6 had free text for the work and a reminder for each kind of it.
    internal fun upgraded() = copy(services = services.map {
        if (it.work.isBlank()) it else it.copy(work = "", notes = listOf(it.work, it.notes).filter(String::isNotBlank).joinToString(". "))
    }).withOneReminder()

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

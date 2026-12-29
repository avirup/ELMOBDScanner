package com.avirup.elmobd.vehicles

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable

// Regular maintenance of any car with a combustion engine. The names are stored, so do not rename them.
enum class ServiceItem(val label: String) {
    EngineOil("Engine oil and filter"), AirFilter("Air filter"), CabinFilter("Cabin air filter"), FuelFilter("Fuel filter"),
    SparkPlugs("Spark plugs"), Coolant("Coolant"), BrakeFluid("Brake fluid"), BrakePads("Brake pads"),
    GearboxOil("Gearbox oil"), DriveBelt("Drive belt"), WheelAlignment("Wheel alignment"), TyreRotation("Tyre rotation");

    fun fits(energy: Energy?) = this != SparkPlugs || energy != Energy.Diesel
}

// One visit. "notes" holds all other work. "work" is only read from formats 4 to 6, see Garage.upgraded.
@Serializable
data class Service(val date: String, val work: String = "", val km: Int, val nextKm: Int?, val cost: Double?,
                   val nextDate: String? = null, val notes: String = "", val items: List<ServiceItem> = emptyList()) {
    val reminds get() = nextKm != null || nextDate != null
}

fun List<Service>.inOrder() = sortedWith(compareBy({ it.date }, { it.km }))

// How far the car is from its reminder. The limit that is used up further decides, by distance or by date.
class NextService(val visit: Service, km: Int, today: LocalDate) {
    val kmLeft = visit.nextKm?.minus(km)
    val daysLeft = visit.nextDate?.let { ChronoUnit.DAYS.between(today, LocalDate.parse(it)).toInt() }
    private val byKm = kmLeft?.let { share(it, visit.nextKm!! - visit.km) }
    private val byDate = daysLeft?.let {
        share(it, ChronoUnit.DAYS.between(LocalDate.parse(visit.date), LocalDate.parse(visit.nextDate)).toInt())
    }
    val distanceDecides = (byKm ?: -1f) >= (byDate ?: -1f)
    val used = maxOf(byKm ?: 0f, byDate ?: 0f).coerceIn(0f, 1f)
    val due = (kmLeft != null && kmLeft <= 0) || (daysLeft != null && daysLeft <= 0)
    val soon = used >= 0.9f

    private fun share(left: Int, whole: Int) = if (whole <= 0) 1f else 1 - left.toFloat() / whole
}

// Null without a reminder.
fun Garage.nextService(today: LocalDate): NextService? = reminder?.let { NextService(it, currentKm ?: it.km, today) }

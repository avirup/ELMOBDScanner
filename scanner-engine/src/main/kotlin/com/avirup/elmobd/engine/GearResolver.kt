package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.vehicles.Tuning
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// "label" is null when no gear is certain. That never means neutral.
data class Gear(val label: String? = null, val learning: Boolean = false)

// Where the gear of this car can come from, in the order in which it is used.
enum class GearSource { Ecu, File, Learned }

fun gearSources(offered: List<Capability>, tuning: Tuning, file: VehicleFile?): List<GearSource> = buildList {
    if (offered.any { it.measurement.id == GEAR }) add(GearSource.Ecu)
    if (!file?.gearing.isNullOrEmpty()) add(GearSource.File) else if (tuning.gearing.isNotEmpty()) add(GearSource.Learned)
}

// Engine speed for each km/h, from first gear up. Empty when nobody knows it.
internal fun gearing(tuning: Tuning, file: VehicleFile?) = file?.gearing.orEmpty().ifEmpty { tuning.gearing }

// Too little speed gives no usable ratio, and a clutch slips there.
internal fun canMatch(rpm: Double, speed: Double) = speed >= 10 && rpm >= 1000

internal object GearResolver {
    private val FRESH = 2.seconds
    private val LONGEST = 4.seconds
    private val APART = 800.milliseconds
    private const val TOLERANCE = 0.06

    // Some ECUs send a code without a meaning while the car moves. That is not a gear.
    fun reported(reading: Reading?): String? {
        if (reading == null || reading.stale) return null
        return ((reading.sample as? Evidence.Known)?.value as? MeasuredValue.Code)?.label
    }

    // Two pairs in a row must fit the same gear, or a clutch that is just being pressed would show one.
    fun calculated(rpm: List<HistoryPoint>, speed: List<HistoryPoint>, now: Duration, gearing: List<Double>): Int? {
        val newest = rpm.lastOrNull() ?: return null
        val speeds = speed.takeLast(2)
        if (speeds.size < 2 || now - newest.at > FRESH || now - speeds[1].at > FRESH || now - speeds[0].at > LONGEST) return null
        val gear = match(newest.value, speeds[1].value, gearing) ?: return null
        var before: Duration? = null
        for (point in speeds.asReversed()) {
            // Each speed needs its own engine speed.
            val near = rpm.filter { val limit = before; limit == null || it.at < limit }.minByOrNull { (it.at - point.at).absoluteValue } ?: return null
            if ((near.at - point.at).absoluteValue > APART || match(near.value, point.value, gearing) != gear) return null
            before = near.at
        }
        return gear
    }

    private fun match(rpm: Double, speed: Double, gearing: List<Double>): Int? {
        if (!canMatch(rpm, speed)) return null
        // The nearest one, because close gears can both lie within the tolerance.
        val best = gearing.indices.minByOrNull { abs(rpm / speed / gearing[it] - 1) } ?: return null
        return (best + 1).takeIf { abs(rpm / speed / gearing[best] - 1) <= TOLERANCE }
    }
}

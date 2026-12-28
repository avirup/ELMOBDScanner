package com.avirup.elmobd.engine

import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.vehicles.GearProgress
import com.avirup.elmobd.vehicles.GearRun
import com.avirup.elmobd.vehicles.isGearing
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Learns the gearing from ordinary driving. In one gear, engine speed for each km/h stays the same, so the gears
// appear as separate groups. Not safe for several threads.
internal class GearLearner {
    private class Matched(val at: Duration, val ratio: Double)

    private val runs = ArrayDeque<GearRun>()
    private val current = mutableListOf<Matched>()
    private var stood = false
    private var done = Duration.ZERO
    private var car: VehicleScope? = null
    private var ecu: String? = null
    private var record: String? = null

    // A new connection can continue a saved car's work, but never an unfinished stretch. "id" is the saved car, which can
    // change when the driver confirms or forgets it.
    fun follow(vehicle: VehicleScope, main: String?, saved: GearProgress? = null, id: String? = null) {
        if (vehicle === car && main == ecu && id == record) return
        clear()
        car = vehicle
        ecu = main
        record = id
        if (saved != null && saved.ecu == main) runs.addAll(saved.runs)
    }

    fun progress(): GearProgress? = ecu?.takeIf { runs.isNotEmpty() }?.let { GearProgress(it, runs.toList()) }

    fun clear() {
        runs.clear()
        current.clear()
        stood = false
    }

    // Takes what is new in the history. True when there is something new to learn from.
    fun read(rpm: List<HistoryPoint>, speed: List<HistoryPoint>): Boolean {
        val before = runs.lastOrNull()
        for (point in speed) {
            if (point.at <= done) continue
            // The engine speed at that moment lies between two readings, so the next one is needed too.
            val next = rpm.firstOrNull { it.at >= point.at } ?: break
            done = point.at
            take(point, engineSpeed(rpm, next, point.at))
        }
        return runs.lastOrNull() !== before
    }

    private fun engineSpeed(rpm: List<HistoryPoint>, next: HistoryPoint, at: Duration): Double? {
        if (next.at == at) return next.value
        val last = rpm.lastOrNull { it.at < at } ?: return null
        val apart = next.at - last.at
        return if (next.joined && apart <= APART) last.value + (next.value - last.value) * ((at - last.at) / apart) else null
    }

    private fun take(speed: HistoryPoint, rpm: Double?) {
        if (!speed.joined) {
            end()
            // Nobody knows what happened in the gap.
            stood = false
        }
        if (speed.value == 0.0) {
            end()
            stood = true
        } else if (rpm == null || !canMatch(rpm, speed.value)) end() else {
            val ratio = rpm / speed.value
            // Whole km/h are coarse at low speed.
            val tolerance = 0.02 + 0.6 / speed.value
            if (current.isNotEmpty() && (current.size == LONGEST || abs(ratio / current.map { it.ratio }.average() - 1) > tolerance)) end()
            current += Matched(speed.at, ratio)
        }
    }

    private fun end() {
        // A slipping clutch or a gear change is rarely steady for that long.
        if (current.size >= 3 && current.last().at - current.first().at >= STEADY) {
            runs += GearRun(median(current.map { it.ratio }), stood)
            if (runs.size > GearProgress.MAX_RUNS) runs.removeFirst()
            stood = false
        }
        current.clear()
    }

    // The gearing after what was learned, or "known" as long as that is not certain.
    fun gearing(known: List<Double>): List<Double> {
        val groups = groups()
        val gears = groups.filter { it.size >= ENOUGH }
        val top = gears.firstOrNull() ?: return known
        if (!certain(groups, gears)) {
            // There is a gear below the one that was taken for the first. The old numbers are wrong.
            return if (known.isNotEmpty() && median(top.map { it.ratio }) > known.first() * NEXT) emptyList() else known
        }
        val found = gears.map { gear -> median(gear.map { it.ratio }) }
        // Gears that were not used lately.
        val all = (found + known.filter { old -> found.none { abs(old / it - 1) <= SAME } }).sortedDescending()
        val next = if (plausible(all)) all else found
        // Nothing is saved for a tiny difference.
        return if (next.size == known.size && next.zip(known).all { (new, old) -> abs(new / old - 1) < 0.02 }) known else next
    }

    // From the lowest gear up. A gap in the ratios ends a group.
    private fun groups(): List<List<GearRun>> {
        val groups = mutableListOf<MutableList<GearRun>>()
        for (run in runs.sortedByDescending { it.ratio }) {
            val last = groups.lastOrNull()
            if (last != null && run.ratio >= last.last().ratio * 0.96) last.add(run) else groups.add(mutableListOf(run))
        }
        return groups
    }

    private fun certain(groups: List<List<GearRun>>, gears: List<List<GearRun>>): Boolean {
        // A gearbox without fixed gears fills the space between the groups, or makes them wide.
        if (gears.sumOf { it.size } < groups.sumOf { it.size } * 0.8 || gears.any { it.first().ratio > it.last().ratio * 1.14 }) return false
        val starts = runs.count { it.first }
        val inTop = gears.first().count { it.first }
        return inTop >= STARTS && inTop * 2 > starts && plausible(gears.map { gear -> median(gear.map { it.ratio }) })
    }

    // Each step to the next gear is a little smaller than the one before. After a skipped gear it is not.
    private fun plausible(gears: List<Double>): Boolean {
        if (gears.size < 3 || !isGearing(gears) || gears.first() < FIRST) return false
        val steps = gears.zipWithNext { lower, higher -> lower / higher }
        return steps.all { it <= 2.1 } && steps.zipWithNext().all { (step, next) -> next <= step * 1.05 && step <= next * 1.35 }
    }

    private fun median(values: List<Double>) = values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    private companion object {
        val APART = 2.seconds
        val STEADY = 800.milliseconds
        const val LONGEST = 25
        const val ENOUGH = 4
        const val STARTS = 5
        const val SAME = 0.08
        const val NEXT = 1.13
        // The second gear of a car is usually longer than this. Otherwise a driver who always starts in second would get wrong numbers.
        const val FIRST = 95.0
    }
}

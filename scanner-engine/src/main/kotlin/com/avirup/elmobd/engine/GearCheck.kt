package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.Outcome
import kotlin.time.Duration.Companion.milliseconds

// Compares a value with the gear that follows from engine and road speed. Anything that the ECU works out from the same
// two follows it as well, so the moments between the gears decide.
internal class GearCheck(replies: List<RecordedReply>, private val gearing: List<Double>) {
    private val known = CandidateValues.of(listOf(replies)).known
    private val rpm = known.find { it.measurement.id == ENGINE_SPEED }
    private val speed = known.find { it.measurement.id == ROAD_SPEED }

    fun check(series: CandidateValue): Checked {
        if (rpm == null || speed == null || gearing.isEmpty()) return Checked(Outcome.Unclear, 0, 0, note = "the gearing of this car is not known")
        val engine = rpm.points()
        val road = speed.points()
        val codes = mutableMapOf<Int, MutableList<Double>>()
        val between = mutableListOf<Double>()
        fun gear(at: Long): Int? {
            val e = rpm.moments.at.until(at)
            val r = speed.moments.at.until(at)
            return GearResolver.calculated(engine.subList(maxOf(0, e - 12), e), road.subList(maxOf(0, r - 6), r), at.milliseconds, gearing)
        }
        for (i in series.values.indices) {
            val at = series.moments.at[i]
            if ((speed.at(at) ?: continue) < ROLLING) continue
            // The same before and after it. In the middle of a change nobody knows which one is right.
            val gear = gear(at)
            if (gear != gear(at + AFTER)) continue
            if (gear == null) between += series.values[i] else codes.getOrPut(gear) { mutableListOf() } += series.values[i]
        }
        val used = codes.filterValues { it.size >= ENOUGH }
        if (used.size < 3) return Checked(Outcome.Unclear, 0, used.size, note = "fewer than three gears were driven")
        val usual = used.mapValues { (_, values) -> values.groupingBy { it }.eachCount().maxBy { it.value }.key }
        val clean = used.count { (gear, values) -> values.count { it == usual[gear] } >= values.size * 0.85 }
        val distinct = usual.values.distinct().size == usual.size
        if (!distinct || clean == 0) return Checked(Outcome.Failed, 0, used.size, note = "not one value for each gear")
        if (clean < used.size) return Checked(Outcome.Mixed, clean, used.size)
        // With the clutch pressed a gear keeps a code or shows one fixed other. A ratio goes through everything between.
        if (between.size < ENOUGH) return Checked(Outcome.Passed, clean, used.size, note = "follows the gear ratio, no clutch moments seen")
        val other = between.filter { it !in usual.values }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val fixed = between.count { it in usual.values || it == other }
        return Checked(Outcome.Passed, clean, used.size, note = if (fixed >= between.size * 0.9) TestJudge.ESTIMATED else "follows the gear ratio")
    }

    private fun KnownReading.points() = values.indices.map { HistoryPoint(moments.at[it].milliseconds, values[it], it > 0 && moments.run[it] == moments.run[it - 1]) }

    // How many of them are not later than "at".
    private fun LongArray.until(at: Long) = binarySearch(at).let { if (it >= 0) it + 1 else -it - 1 }

    private companion object {
        const val AFTER = 400L
        const val ROLLING = 10.0
        const val ENOUGH = 5
    }
}

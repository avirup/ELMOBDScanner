package com.avirup.elmobd.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// How likely it is that a person chose the numbers of a formula. "Usual" also has an offset that sensors often have.
enum class FormulaKind { Fitted, Simple, Usual }

data class Formula(val factor: Double, val offset: Double, val kind: FormulaKind = FormulaKind.Fitted) {
    fun of(raw: Double) = raw * factor + offset
}

// A value that moves with a known reading. "error" is the mean difference on data that was not used for the formula, and
// "share" compares it with how much the reading itself moves: 0 is perfect, 1 is a guess.
// "drift" says that the reading hardly turned. Two values that only rise together prove little.
class Follows(val known: KnownReading, val formula: Formula, val error: Double, val share: Double, val delayMs: Long, val drift: Boolean)

enum class Changes { Standing, Moving, Both }

// What one value does. "follows" starts with the closest reading. "changes" is null when the road speed is not known.
class ValueProfile(val value: CandidateValue, val follows: List<Follows>, val changesPerMinute: Double, val changes: Changes?, val neighbours: Int)

class Profiles(val values: List<ValueProfile>, val known: List<KnownReading>, val constantBytes: Int) {
    // The best value for a known reading comes first. Among those that are about equally close, a formula that a person
    // would choose wins.
    fun matching(id: String): List<ValueProfile> {
        val all = values.mapNotNull { profile -> profile.follows.find { it.known.measurement.id == id }?.let { profile to it } }
        fun error(match: Follows) = max(match.error, match.known.resolution / 2)
        val best = all.minOfOrNull { error(it.second) } ?: return emptyList()
        return all.sortedWith(compareBy({ error(it.second) > best * 1.4 }, { -it.second.formula.kind.ordinal }, { it.second.error })).map { it.first }
    }
}

// Whether a known reading moved enough to compare anything with it.
val KnownReading.tells get() = moments.size >= 16 && values.max() - values.min() >= ProfileFinder.STEPS * resolution

// Takes a few seconds for ten minutes of ten blocks, so not on the UI thread. It can be cancelled.
suspend fun profiles(data: CandidateValues): Profiles {
    val finder = ProfileFinder(data)
    val found = data.values.map {
        currentCoroutineContext().ensureActive()
        finder.profile(it)
    }
    return Profiles(found, data.known, data.constantBytes)
}

internal class ProfileFinder(private val data: CandidateValues) {
    private val known = data.known.filter { it.tells }
    private val speed = data.known.find { it.measurement.id == ROAD_SPEED }

    fun profile(value: CandidateValue): ValueProfile {
        val moments = value.moments
        var changes = 0
        var standing = 0
        var minutes = 0.0
        var unknown = 0
        for (i in 1 until moments.size) {
            if (moments.run[i] != moments.run[i - 1]) continue
            minutes += (moments.at[i] - moments.at[i - 1]) / 60_000.0
            if (value.values[i] == value.values[i - 1]) continue
            changes++
            val at = speed?.at(moments.at[i])
            if (at == null) unknown++ else if (at == 0.0) standing++
        }
        val told = changes - unknown
        val moved = speed != null && speed.values.any { it > 0 }
        val where = when {
            !moved || told == 0 || unknown > changes / 2 -> null
            standing == told -> Changes.Standing
            standing == 0 -> Changes.Moving
            else -> Changes.Both
        }
        val follows = if (value.distinct < 4) emptyList() else known.mapNotNull { follows(value, it) }.sortedBy { it.share }
        return ValueProfile(value, follows, if (minutes > 0) changes / minutes else 0.0, where, neighbours(value))
    }

    // How many values of the same kind lie side by side, with this one.
    private fun neighbours(value: CandidateValue): Int {
        val place = value.place
        fun like(step: Int) = data.values.any { other -> other.places.any {
            it.ecu == place.ecu && it.wire == place.wire && it.width == place.width && it.bit == place.bit + step * place.width
        } && other.behaviour == value.behaviour && other.low <= value.high && value.low <= other.high }
        return 1 + generateSequence(1) { it + 1 }.takeWhile { like(it) }.count() + generateSequence(-1) { it - 1 }.takeWhile { like(it) }.count()
    }

    private class Pairs(val x: DoubleArray, val y: DoubleArray)
    private class Fit(val formula: Formula, val fitError: Double, val error: Double, val share: Double)

    private fun follows(value: CandidateValue, reading: KnownReading): Follows? {
        var best: Triple<Fit, Pairs, Long>? = null
        for (delay in DELAYS) {
            val pairs = pairs(value, reading, delay)
            val fit = fit(pairs.x, pairs.y, reading.resolution, natural = false) ?: continue
            // The delay is part of the fit, so it is chosen by the fitted half alone.
            if (best == null || fit.fitError < best.first.fitError) best = Triple(fit, pairs, delay)
        }
        val (_, pairs, delay) = best ?: return null
        val fit = fit(pairs.x, pairs.y, reading.resolution, natural = true)?.takeIf { it.share <= WORST } ?: return null
        if (coincidence(pairs, reading.resolution)) return null
        return Follows(reading, fit.formula, fit.error, fit.share, delay, turns(reading) < 3)
    }

    // The same moments for both. The one that is read less often keeps its own, and the other lies between two replies.
    private fun pairs(value: CandidateValue, reading: KnownReading, delay: Long): Pairs {
        val sparse = reading.moments.size < value.moments.size
        val base = if (sparse) reading.moments else value.moments
        val x = ArrayList<Double>(base.size)
        val y = ArrayList<Double>(base.size)
        val other = if (sparse) Between(value.moments, value.values) else Between(reading.moments, reading.values)
        for (i in 0 until base.size) {
            val found = other.at(base.at[i] + if (sparse) delay else -delay, base.run[i]) ?: continue
            x += if (sparse) found else value.values[i]
            y += if (sparse) reading.values[i] else found
        }
        return Pairs(x.toDoubleArray(), y.toDoubleArray())
    }

    // Fits on every other twelfth of the data and measures the error on the rest. Null when either part hardly changed.
    private fun fit(x: DoubleArray, y: DoubleArray, resolution: Double, natural: Boolean): Fit? {
        val size = max(4, y.size / 12)
        val fitted = y.indices.filter { it / size % 2 == 0 }.toIntArray()
        val tested = y.indices.filter { it / size % 2 == 1 }.toIntArray()
        for (part in listOf(fitted, tested)) {
            if (part.size < 8) return null
            if (part.maxOf { y[it] } - part.minOf { y[it] } < STEPS * resolution) return null
            if (part.asSequence().map { x[it] }.distinct().take(4).count() < 4) return null
        }
        val line = robust(x, y, fitted) ?: return null
        if (line.factor == 0.0) return null
        val fitError = error(x, y, fitted, line)
        val formula = if (natural) simpler(x, y, fitted, line, max(fitError * 1.1, fitError + max(resolution / 4, spread(y, fitted) / 200))) else line
        val error = error(x, y, tested, formula)
        val moves = spread(y, tested)
        if (moves == 0.0) return null
        // The reading itself is rounded. That is not an error of the formula.
        return Fit(formula, fitError, error, max(0.0, error - resolution / 4) / moves)
    }

    // How far the reading usually is from its middle.
    private fun spread(y: DoubleArray, part: IntArray): Double {
        val middle = part.map { y[it] }.sorted()[part.size / 2]
        return part.sumOf { abs(y[it] - middle) } / part.size
    }

    private fun error(x: DoubleArray, y: DoubleArray, part: IntArray, formula: Formula) = part.sumOf { abs(y[it] - formula.of(x[it])) } / part.size

    private fun line(x: DoubleArray, y: DoubleArray, part: List<Int>): Formula? {
        val mx = part.sumOf { x[it] } / part.size
        val my = part.sumOf { y[it] } / part.size
        val spread = part.sumOf { (x[it] - mx) * (x[it] - mx) }
        if (spread == 0.0) return null
        val factor = part.sumOf { (x[it] - mx) * (y[it] - my) } / spread
        return Formula(factor, my - factor * mx)
    }

    // A second try without the points far away, because two bytes are sometimes read in the middle of a fast change.
    private fun robust(x: DoubleArray, y: DoubleArray, part: IntArray): Formula? {
        val first = line(x, y, part.asList()) ?: return null
        val away = part.map { abs(y[it] - first.of(x[it])) }
        val limit = max(4 * away.sorted()[away.size / 2], 1e-9)
        val near = part.indices.filter { away[it] <= limit }.map { part[it] }
        return if (near.size < part.size * 0.8) first else line(x, y, near) ?: first
    }

    // A formula that a person would write and that fits as well. The ECU's makers do not choose 0.2513.
    private fun simpler(x: DoubleArray, y: DoubleArray, part: IntArray, line: Formula, worst: Double): Formula {
        if (line.factor > 0) {
            val usual = SCALES.filter { abs(it / line.factor - 1) <= 0.15 }.flatMap { scale -> OFFSETS.map { Formula(scale, it, FormulaKind.Usual) } }
                .minByOrNull { error(x, y, part, it) }
            if (usual != null && error(x, y, part, usual) <= worst) return usual
        }
        val size = abs(line.factor)
        val scale = SCALES.minBy { abs(it / size - 1) }
        if (abs(scale / size - 1) > 0.03) return line
        val factor = if (line.factor < 0) -scale else scale
        val offset = part.map { y[it] - factor * x[it] }.sorted()[part.size / 2].roundToInt().toDouble()
        return Formula(factor, offset, FormulaKind.Simple).takeIf { error(x, y, part, it) <= worst } ?: line
    }

    // The same check with the reading moved in time. When that often passes as well, the match says nothing.
    // A move after which the reading looks like itself again proves nothing, such as revving in an even rhythm.
    private fun coincidence(pairs: Pairs, resolution: Double): Boolean {
        val size = pairs.y.size
        var tried = 0
        var passed = 0
        for (attempt in 0 until TRIES) {
            val move = (size * (0.1 + 0.8 * (attempt + 0.37) / TRIES)).toInt()
            val moved = DoubleArray(size) { pairs.y[(it + move) % size] }
            if (fits(pairs.y, moved, resolution, WORST * 1.5)) continue
            tried++
            if (fits(pairs.x, moved, resolution, WORST)) passed++
        }
        // With too few moves left, chance cannot be ruled out.
        return tried < TRIES / 4 || passed > tried * CHANCE
    }

    private fun fits(x: DoubleArray, y: DoubleArray, resolution: Double, worst: Double) = fit(x, y, resolution, natural = false)?.let { it.share <= worst } == true

    // How often it passed the middle of its range, clearly from one side to the other.
    private fun turns(reading: KnownReading): Int {
        val low = reading.values.min()
        val high = reading.values.max()
        val middle = (low + high) / 2
        val margin = (high - low) / 10
        var side = 0
        var count = 0
        for (value in reading.values) {
            val now = if (value > middle + margin) 1 else if (value < middle - margin) -1 else continue
            if (side != 0 && now != side) count++
            side = now
        }
        return count
    }

    companion object {
        // A reading must move by this many of its smallest steps.
        const val STEPS = 5
        private const val WORST = 0.2
        private const val TRIES = 40
        private const val CHANCE = 0.05
        private val DELAYS = (-400L..1000L step 200).toList()
        private val OFFSETS = listOf(0.0, -40.0, -48.0, -50.0)
        // Halves and doubles, round numbers, and a byte that fills 100 percent.
        private val SCALES = ((-3..12).map { 1.0 / (1 shl maxOf(it, 0)) * (1 shl maxOf(-it, 0)) } +
            listOf(0.001, 0.01, 0.1, 1.0, 10.0).flatMap { ten -> listOf(1.0, 2.0, 2.5, 5.0).map { it * ten } } +
            listOf(100.0 / 255, 100.0 / 256, 0.75, 1.25, 1.5)).distinct().sorted()
    }
}

// What was read at a moment, between its two nearest replies. Ask for rising moments, because it only looks forward.
private class Between(private val moments: Moments, private val values: DoubleArray) {
    private val longest = moments.usual * 3
    private var next = 0

    fun at(moment: Long, run: Int): Double? {
        while (next < moments.size && moments.at[next] < moment) next++
        if (next == moments.size || moments.run[next] != run) return null
        if (moments.at[next] == moment) return values[next]
        val last = next - 1
        if (last < 0 || moments.run[last] != run || moments.at[next] - moments.at[last] > longest) return null
        val share = (moment - moments.at[last]).toDouble() / (moments.at[next] - moments.at[last])
        return values[last] + (values[next] - values[last]) * share
    }
}

// The last reply before a moment, when it is recent.
internal fun KnownReading.at(moment: Long, oldest: Long = 3_000): Double? {
    val found = moments.at.binarySearch(moment).let { if (it >= 0) it else -it - 2 }
    return if (found < 0 || moment - moments.at[found] > oldest) null else values[found]
}

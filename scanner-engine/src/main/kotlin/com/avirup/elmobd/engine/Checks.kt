package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.CheckKind
import com.avirup.elmobd.vehicles.CheckResult
import com.avirup.elmobd.vehicles.Expectation
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.GuidedTest
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Outcome
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.ValuePlace
import kotlin.math.abs
import kotlin.math.max

// The raw number at a place, in every reply that is long enough.
internal fun List<RecordedReply>.series(place: ValuePlace): CandidateValue? {
    val rows = mutableListOf<RecordedReply>()
    val runs = mutableListOf<Int>()
    var run = 0
    for (reply in this) {
        if (reply.event != null) run++
        if (reply.outcome != TripOutcome.Value || reply.ecu != place.ecu || reply.wire != place.wire || reply.raw.size * 8 < place.bit + place.width) continue
        rows += reply
        runs += run * 1_000 + reply.connection
    }
    if (rows.isEmpty()) return null
    return CandidateValue(listOf(place), Moments(LongArray(rows.size) { rows[it].sentMs }, runs.toIntArray()), DoubleArray(rows.size) { raw(rows[it].raw, place) })
}

private fun raw(bytes: List<Int>, place: ValuePlace): Double {
    val used = if (place.littleEndian) bytes.subList(place.byte, (place.bit + place.width) / 8).asReversed() else bytes
    val first = if (place.littleEndian) 0 else place.bit
    var value = 0L
    for (bit in first until first + place.width) value = value shl 1 or (used[bit / 8] shr (7 - bit % 8) and 1).toLong()
    return value.toDouble()
}

// What one check of one value says. "clean" counts rounds.
internal class Checked(val outcome: Outcome, val clean: Int, val rounds: Int, val error: Double? = null, val note: String? = null)

// The replies of one step that count, without the moments in which the ECU or the driver were still busy.
private class Window(val round: Int, val state: String, val from: Long, val to: Long, val typed: Double?)

// Judges a finished test on its recording. Only the app does this, never the LLM.
class TestJudge(private val test: GuidedTest, private val steps: List<StepRecord>, private val replies: List<RecordedReply>, private val gearing: List<Double> = emptyList()) {
    private val data = CandidateValues.of(listOf(replies))

    fun judge(findings: Findings, session: String, order: String, now: Long): Map<String, List<CheckResult>> =
        test.expect.mapNotNull { expected ->
            val (value, meaning) = findings.meaning(expected.meaning) ?: return@mapNotNull null
            // A run that was split holds only some of the blocks.
            val series = replies.series(value.place) ?: return@mapNotNull null
            expected.meaning to result(expected, meaning, series, session, order, now)
        }.groupBy({ it.first }, { it.second })

    private fun result(expected: Expectation, meaning: Meaning, series: CandidateValue, session: String, order: String, now: Long): CheckResult {
        var found = check(expected, meaning, series)
        var rivals = emptyList<ValuePlace>()
        var readings = emptyList<String>()
        if (found.outcome == Outcome.Passed && expected.check != CheckKind.Same) {
            if (coincidence(expected, meaning, series)) found = Checked(Outcome.Coincidence, found.clean, found.rounds, found.error, "also fits with shifted step times")
            else {
                rivals = data.values.filter { other -> other.places.none { it.overlaps(series.place) } && check(expected, null, other).outcome == Outcome.Passed }.map { it.place }
                readings = data.known.filter { it.measurement.id != expected.reading && it.tells &&
                    check(expected, null, CandidateValue(listOf(series.place), it.moments, it.values), least = 1).outcome == Outcome.Passed }.map { it.measurement.name }
            }
        }
        val ratio = expected.reading == GEAR && found.outcome == Outcome.Passed && found.note != ESTIMATED
        return CheckResult(test.id, session, now, order, expected.check, found.outcome, found.clean, found.rounds, rivals, readings, ratio, found.error, found.note)
    }

    // "least" is the number of replies each step needs. Known readings are asked less often than the blocks.
    private fun check(expected: Expectation, meaning: Meaning?, series: CandidateValue, shift: Long = 0, least: Int = TestLimits.REPLIES): Checked {
        val windows = windows(expected.during, shift)
        return when (expected.check) {
            CheckKind.FollowsSwitch, CheckKind.OnePerOption -> states(expected.during, windows, series, least)
            CheckKind.MatchesTyped -> typed(windows, series, meaning, expected.error)
            CheckKind.FollowsKnown -> if (expected.reading == GEAR) GearCheck(replies, gearing).check(series) else follows(expected, series, meaning)
            CheckKind.Same -> same(expected, windows, series)
        }
    }

    // What was typed belongs to the step itself. A step that changes something is measured in the same way.
    private fun windows(step: Int, shift: Long) = steps.filter { it.step == step }
        .map { Window(it.round, it.state, it.confirmedMs + TestLimits.SETTLE_MS + shift, it.endMs + shift, it.typed) }

    private fun CandidateValue.within(window: Window): List<Double> =
        moments.at.indices.filter { moments.at[it] in window.from..window.to }.map { values[it] }

    // One state for each option, the same whenever it returns. A switch is the same with two options.
    private fun states(step: Int, windows: List<Window>, series: CandidateValue, least: Int = TestLimits.REPLIES): Checked {
        val rounds = windows.groupBy { it.round }.values.filter { round -> round.map { it.state }.distinct().size >= 2 }
        val need = if (test.steps.getOrNull(step)?.kind == StepKind.Switch) TestLimits.SWITCH_ROUNDS else 2
        val read = rounds.map { round -> round.map { it.state to series.within(it) } }.filter { round -> round.all { it.second.size >= least } }
        if (read.size < need) return Checked(Outcome.Unclear, 0, read.size, note = "too few complete rounds")
        val usual = read.flatten().groupBy({ it.first }, { it.second }).mapValues { (_, all) -> middle(all.map(::middle)) }
        val levels = usual.values.sorted()
        val apart = levels.zipWithNext { a, b -> b - a }.min()
        if (levels.last() == levels.first()) return Checked(Outcome.Failed, 0, read.size, note = "did not react")
        if (apart == 0.0) return Checked(Outcome.Mixed, 0, read.size, note = PARTLY)
        val clean = read.count { round -> round.all { (state, values) ->
            val nearest = usual.minBy { abs(it.value - middle(values)) }
            // A few replies from the middle of a change are allowed.
            nearest.key == state && values.count { abs(it - usual.getValue(state)) < apart / 2 } >= values.size * 0.8
        } }
        return Checked(when (clean) { read.size -> Outcome.Passed; 0 -> Outcome.Failed; else -> Outcome.Mixed }, clean, read.size)
    }

    private fun typed(windows: List<Window>, series: CandidateValue, meaning: Meaning?, allowed: Double?): Checked {
        val pairs = windows.mapNotNull { window ->
            val values = series.within(window)
            if (window.typed == null || values.size < TestLimits.REPLIES) null else middle(values) to window.typed
        }
        val given = meaning?.factor?.let { Formula(it, meaning.offset ?: 0.0) }
        val distinct = pairs.map { it.second }.distinct().size
        if (distinct < (if (given == null) 3 else 2)) return Checked(Outcome.Unclear, 0, pairs.size, note = "needs ${if (given == null) 3 else 2} different entries")
        // One entry is always kept out of the fit, because two points always fit a line.
        val tested = if (given != null) pairs else pairs.takeLast(1)
        val formula = given ?: line(pairs.dropLast(1)) ?: return Checked(Outcome.Failed, 0, pairs.size, note = "did not react")
        val range = pairs.maxOf { it.second } - pairs.minOf { it.second }
        val limit = allowed ?: max(range * 0.1, abs(formula.factor))
        val errors = tested.map { abs(formula.of(it.first) - it.second) }
        val clean = errors.count { it <= limit }
        return Checked(when (clean) { tested.size -> Outcome.Passed; 0 -> Outcome.Failed; else -> Outcome.Mixed }, clean, tested.size, errors.average())
    }

    private fun line(pairs: List<Pair<Double, Double>>): Formula? {
        val mx = pairs.sumOf { it.first } / pairs.size
        val my = pairs.sumOf { it.second } / pairs.size
        val spread = pairs.sumOf { (it.first - mx) * (it.first - mx) }
        if (spread == 0.0) return null
        val factor = pairs.sumOf { (it.first - mx) * (it.second - my) } / spread
        return if (factor == 0.0) null else Formula(factor, my - factor * mx)
    }

    private fun follows(expected: Expectation, series: CandidateValue, meaning: Meaning?): Checked {
        val known = data.known.find { it.measurement.id == expected.reading }
        if (known == null || !known.tells) return Checked(Outcome.Unclear, 0, 0, note = "the known reading hardly changed")
        return followsKnown(known, series, meaning, expected.error)
    }

    private fun same(expected: Expectation, windows: List<Window>, series: CandidateValue): Checked {
        val kind = test.steps.getOrNull(expected.during)?.kind
        if (kind == StepKind.Switch || kind == StepKind.Select) {
            val reaction = states(expected.during, windows, series)
            val still = reaction.rounds - reaction.clean
            return when (reaction.outcome) {
                Outcome.Passed -> Checked(Outcome.Failed, 0, reaction.rounds, note = "it reacted")
                Outcome.Failed -> Checked(Outcome.Passed, reaction.rounds, reaction.rounds)
                Outcome.Mixed -> Checked(if (reaction.note == null && reaction.clean <= reaction.rounds / 2) Outcome.Passed else Outcome.Mixed, still, reaction.rounds)
                else -> reaction
            }
        }
        val levels = windows.map { series.within(it) }.filter { it.size >= TestLimits.REPLIES }.map(::middle)
        if (levels.size < 2) return Checked(Outcome.Unclear, 0, levels.size, note = "too few complete rounds")
        // Other steps have no opposite state, so a small change of a moving value cannot be judged.
        return if (levels.distinct().size == 1) Checked(Outcome.Passed, levels.size, levels.size) else Checked(Outcome.Mixed, 0, levels.size)
    }

    // Repeats the check with the step times moved. Only moves that really mix the states count, because a regular rhythm
    // fits again after one full round.
    private fun coincidence(expected: Expectation, meaning: Meaning, series: CandidateValue): Boolean {
        if (expected.check != CheckKind.FollowsSwitch && expected.check != CheckKind.OnePerOption) return false
        val windows = windows(expected.during, 0)
        val span = (windows.maxOf { it.to } - windows.minOf { it.from }).toDouble()
        val moves = (1 until 200).map { ((it - 100) / 100.0 * span * 0.6).toLong() }.filter { abs(it) >= 1_000 && mixes(windows, it) }
        val tried = moves.filterIndexed { index, _ -> index % max(1, moves.size / TRIES) == 0 }
            .map { check(expected, meaning, series, it).outcome }.filter { it != Outcome.Unclear }
        return tried.size >= 10 && tried.count { it == Outcome.Passed } > tried.size * CHANCE
    }

    // Whether the moved windows see several real states instead of mostly one.
    private fun mixes(windows: List<Window>, move: Long): Boolean {
        val seen = mutableMapOf<String, MutableMap<String, Long>>()
        for (moved in windows) for (real in windows) {
            val shared = minOf(moved.to + move, real.to) - maxOf(moved.from + move, real.from)
            if (shared > 0) seen.getOrPut(moved.state) { mutableMapOf() }.merge(real.state, shared, Long::plus)
        }
        val total = seen.values.sumOf { it.values.sum() }
        return total > 0 && seen.values.sumOf { it.values.max() } < total * 0.75
    }

    companion object {
        private const val TRIES = 40
        private const val CHANCE = 0.05
        private const val PARTLY = "two options look the same"
        internal const val ESTIMATED = "estimated by the ECU"
    }
}

private fun ValuePlace.overlaps(other: ValuePlace) = ecu == other.ecu && wire == other.wire && bit < other.bit + other.width && other.bit < bit + width
private fun middle(values: List<Double>) = values.sorted()[values.size / 2]

// With a given formula its error counts. Without one the app fits it on one part and tests it on another.
private fun followsKnown(known: KnownReading, series: CandidateValue, meaning: Meaning?, allowed: Double?): Checked {
    val range = known.values.max() - known.values.min()
    val limit = allowed ?: max(range * 0.05, known.resolution)
    if (meaning?.factor == null) {
        val match = ProfileFinder(CandidateValues(listOf(series), listOf(known), 0)).profile(series).follows.firstOrNull() ?: return Checked(Outcome.Failed, 0, 1)
        return Checked(if (allowed != null && match.error > allowed) Outcome.Mixed else Outcome.Passed, 1, 1, match.error)
    }
    val formula = Formula(meaning.factor!!, meaning.offset ?: 0.0)
    val errors = series.moments.at.indices.mapNotNull { i -> known.at(series.moments.at[i])?.let { abs(formula.of(series.values[i]) - it) } }
    if (errors.size < 10) return Checked(Outcome.Unclear, 0, 0, note = "too few replies side by side")
    val error = errors.average()
    return Checked(if (error <= limit) Outcome.Passed else if (error > range * 0.25) Outcome.Failed else Outcome.Mixed, if (error <= limit) 1 else 0, 1, error)
}

// Adds what a finished test showed. "recording" is never judged twice.
fun Findings.with(results: Map<String, List<CheckResult>>, recording: String): Findings = if (recording in judged) this else
    results.entries.fold(this) { all, (id, new) -> all.change(id) { it.copy(results = (it.results + new).trimmed()) } }
        .copy(judged = (judged + recording).takeLast(200))

// Drops the oldest results that prove nothing first. Otherwise many of them would push out the failure that took a finding back.
private fun List<CheckResult>.trimmed(): List<CheckResult> {
    val (clear, open) = withIndex().partition { (_, result) ->
        result.outcome == Outcome.Failed || result.outcome == Outcome.Passed && result.check != CheckKind.Same
    }
    val kept = clear.takeLast(RESULTS)
    return (kept + open.takeLast(RESULTS - kept.size)).sortedBy { it.index }.map { it.value }
}
private const val RESULTS = 20

// Older recordings can only rule out. They never support, because the LLM has seen them.
fun Findings.checkedAgainst(recordings: List<List<RecordedReply>>): Findings {
    val data = CandidateValues.of(recordings)
    val wrong = tests.flatMap { it.expect }.filter { it.check == CheckKind.FollowsKnown && it.reading != GEAR }.filter { expected ->
        val (value, meaning) = meaning(expected.meaning) ?: return@filter false
        val known = data.known.find { it.measurement.id == expected.reading }?.takeIf { it.tells } ?: return@filter false
        val series = data.values.find { value.place in it.places } ?: return@filter false
        // Only a formula that was given can be wrong here.
        meaning.factor != null && meaning.results.isEmpty() && followsKnown(known, series, meaning, expected.error).outcome == Outcome.Failed
    }.map { it.meaning }.toSet()
    return wrong.fold(this) { all, id -> all.change(id) { it.copy(contradicted = true) } }
}

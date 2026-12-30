package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.CheckKind
import com.avirup.elmobd.vehicles.CheckResult
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Origin
import com.avirup.elmobd.vehicles.Outcome

enum class Level(val label: String) { Known("Known"), Likely("Likely"), Possible("Possible"), Idea("Idea"), RuledOut("Ruled out") }

// How strong the evidence is, not a probability. "points" is null when the level needs no number.
class Score(val level: Level, val points: Int?, val reasons: List<String>, val next: String?)

// The scoring rules of the plan, in one place. "value" holds all meanings of the same value.
fun score(meaning: Meaning, value: FoundValue): Score {
    val clear = meaning.results.filter { it.outcome == Outcome.Passed || it.outcome == Outcome.Failed }
    val passed = clear.filter { it.outcome == Outcome.Passed && it.check != CheckKind.Same }
    val failed = clear.filter { it.outcome == Outcome.Failed }
    val reasons = mutableListOf<String>()
    if (meaning.promoted && failed.none { it.at > (passed.maxOfOrNull(CheckResult::at) ?: 0L) })
        return Score(Level.Known, null, listOf("You promoted it") + passed.map { it.words }, null)
    if (failed.isNotEmpty() && passed.isEmpty()) return Score(Level.RuledOut, null, failed.map { it.words }, null)
    if (meaning.contradicted && passed.isEmpty()) return Score(Level.RuledOut, null, listOf("An older recording contradicts it"), null)

    val unclear = meaning.results.filter { it.outcome == Outcome.Mixed || it.outcome == Outcome.Unclear || it.outcome == Outcome.Coincidence }
    if (passed.isEmpty()) {
        val points = when (meaning.origin) {
            Origin.Llm -> (meaning.probability / 2).coerceAtMost(39)
            Origin.File -> 35
            Origin.Maker -> 40
        }
        reasons += when (meaning.origin) {
            Origin.Llm -> "An idea of the LLM, not tested yet".takeIf { meaning.results.isEmpty() } ?: "An idea of the LLM without a clear test"
            Origin.File -> "The vehicle file lists it, but nobody checked it"
            Origin.Maker -> "Known from another car of the same maker"
        }
        return Score(if (points >= 40) Level.Possible else Level.Idea, points, reasons + unclear.map { it.words }, "A test that passes")
    }

    // The same order twice counts as one session.
    val sessions = passed.sortedBy { it.at }.groupBy { it.session }.values.toList().distinctBy { it.first().order }
    val first = sessions.first().maxOf { it.clean }
    val later = sessions.drop(1).sumOf { session -> session.maxOf { it.clean } }
    var points = if (sessions.size == 1) (53 + 3 * first).coerceAtMost(74) else (75 + 3 * later).coerceAtMost(95)
    reasons += passed.map { it.words }
    // A rival is separated as soon as one passed test tells it apart.
    val rivals = passed.map { result -> (result.rivals.map { it.toString() } + result.readings).toSet() }.reduce { all, next -> all intersect next }
    val others = value.meanings.filter { other -> other.id != meaning.id && other.results.any { it.outcome == Outcome.Passed && it.check != CheckKind.Same } &&
        other.results.none { it.outcome == Outcome.Failed } }
    var next = if (sessions.size == 1) "The same test again, in another order" else null
    if (rivals.isNotEmpty()) {
        points = (points - 10 * rivals.size).coerceAtLeast(40)
        reasons += if (rivals.size == 1) "One other value did the same" else "${rivals.size} other values did the same"
        next = "A test that moves it alone"
    }
    if (others.isNotEmpty()) {
        reasons += "${others.first().name} fits as well"
        next = "A test that separates it from ${others.first().name}"
    }
    val ratio = passed.all { it.open }
    if (ratio) {
        reasons += "A value that the ECU works out from the two speeds would do the same"
        next = "A drive with the clutch pressed now and then"
    }
    if (failed.isNotEmpty()) {
        points = 40
        reasons += failed.map { it.words }
        next = "A new test, because the results contradict each other"
    }
    if (rivals.isNotEmpty() || others.isNotEmpty() || ratio) points = points.coerceAtMost(74)
    reasons += unclear.map { it.words }
    return Score(if (points >= 75) Level.Likely else Level.Possible, points, reasons, next)
}

// One line for the driver.
val CheckResult.words get() = when (check) {
    CheckKind.FollowsSwitch -> "Followed the switch $clean of $rounds times"
    CheckKind.OnePerOption -> "Had one value for each option in $clean of $rounds rounds"
    CheckKind.MatchesTyped -> "Matched $clean of $rounds typed values"
    CheckKind.FollowsKnown -> if (outcome == Outcome.Failed) "Did not follow the known reading" else "Followed the known reading"
    CheckKind.Same -> if (outcome == Outcome.Failed) "Reacted when it should have stayed the same" else "Stayed the same"
} + when (outcome) {
    Outcome.Passed, Outcome.Failed -> ""
    Outcome.Mixed -> ", which is unclear"
    Outcome.Coincidence -> ", but also with shifted step times"
    Outcome.Unclear -> ", too little was read"
} + (note?.takeIf { outcome != Outcome.Coincidence && outcome != Outcome.Unclear }?.let { ". ${it.replaceFirstChar(Char::uppercase)}" } ?: "")

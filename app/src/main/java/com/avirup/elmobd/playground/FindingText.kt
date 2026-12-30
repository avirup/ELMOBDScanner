package com.avirup.elmobd.playground

import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.engine.Formula
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.Level
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.PlannedStep
import com.avirup.elmobd.engine.Score
import com.avirup.elmobd.engine.SealedAnswer
import com.avirup.elmobd.engine.SealedResult
import com.avirup.elmobd.engine.score
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.CheckKind
import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.Expectation
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.GuidedTest
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Origin
import com.avirup.elmobd.vehicles.Outcome
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.ValuePlace

internal val Score.text get() = points?.let { "${level.label} · $it" } ?: level.label

// A place for every meaning, also for those without a number.
internal val Score.rank get() = when (level) { Level.Known -> 1_000; Level.RuledOut -> -1; else -> points ?: 0 }

// The best meaning first.
internal fun FoundValue.ranked(): List<Pair<Meaning, Score>> = meanings.map { it to score(it, this) }
    .sortedWith(compareByDescending<Pair<Meaning, Score>> { it.second.rank }.thenByDescending { it.first.probability })

// Still Known. A contradicted one is not listed.
internal fun Findings.promoted(ecu: String): List<Pair<ValuePlace, Meaning>> = values.filter { it.place.ecu == ecu }
    .flatMap { value -> value.meanings.filter { score(it, value).level == Level.Known }.map { value.place to it } }

internal val Meaning.formula: String? get() = factor?.let { "${Formula(it, offset ?: 0.0).text()} ${unit.orEmpty()}".trim() }
internal val Meaning.source get() = when (origin) {
    Origin.Llm -> "The LLM gave it $probability %"
    Origin.File -> "From the vehicle file, not checked"
    Origin.Maker -> "Known from another car of the same maker"
}

internal val Outcome.label get() = when (this) {
    Outcome.Passed -> "Passed"
    Outcome.Failed -> "Failed"
    Outcome.Mixed -> "Unclear"
    Outcome.Coincidence -> "Coincidence"
    Outcome.Unclear -> "Not judged"
}

internal fun Expectation.words(): String = when (check) {
    CheckKind.FollowsSwitch -> "Changes with it every time"
    CheckKind.OnePerOption -> "Has one value for each option"
    CheckKind.MatchesTyped -> "Matches what you type"
    CheckKind.FollowsKnown -> "Follows the " + (if (reading == GEAR) "gear" else reading?.let { MeasurementCatalogue.standard.find(it)?.name }?.replaceFirstChar { it.lowercase() } ?: "known reading")
    CheckKind.Same -> "Stays the same"
}

internal fun PlannedStep.instruction(items: List<ActionItem>): String {
    val item = items.find { it.id == what.item } ?: return what.sentence(items)
    return when (what.kind) {
        StepKind.Switch -> item.command(state == "on")
        StepKind.Select -> item.command(state)
        else -> what.sentence(items)
    }
}

// What the driver should know before a test starts.
internal fun PlannedRun.hints(done: Int, items: List<ActionItem>, perSecond: Double): List<String> = buildList {
    add(if (test.condition == Condition.Moving) "Start it while the car stands. On the move there is nothing to do and nothing to tap, except Stop."
        else "The car must stand still. The test waits for you at each step, and pauses if the car moves.")
    addAll(test.steps.mapNotNull { step -> items.find { it.id == step.item }?.note }.distinct())
    if (parts > 1) add("The adapter is too slow for all blocks at once. This is part $part of $parts.")
    if (done >= parts) add("The order is different this time, so that a value which only changes with time cannot pass twice.")
    add("Changes under ${short((blocks.size + 1) / perSecond)} s may be missed.")
}

internal fun GuidedTest.state(found: Findings): String {
    val sessions = found.values.flatMap { it.meanings }.flatMap { it.results }.filter { it.test == id }.map { it.session }.distinct().size
    return if (sessions == 0) "Not run yet" else "Run ${if (sessions == 1) "once" else "$sessions times"}"
}

internal val SealedResult.label get() = when (this) {
    SealedResult.Named -> "Named"
    SealedResult.OtherPlace -> "Wrong place"
    SealedResult.OtherName -> "Other name"
    SealedResult.Missing -> "Missing"
}

internal fun SealedAnswer.words() = listOfNotNull(place.title, called?.let { "Called \"$it\"" }, level?.let { "Evidence: ${it.label.lowercase()}" },
    error?.let { "Usual difference ${short(it)} ${unit.orEmpty()}".trim() })

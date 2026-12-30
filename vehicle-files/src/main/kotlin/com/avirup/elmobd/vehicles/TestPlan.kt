package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.MeasurementCatalogue
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class Condition {
    @SerialName("engineOff") EngineOff, @SerialName("idle") Idle, @SerialName("revving") Revving, @SerialName("moving") Moving
}

@Serializable
enum class StepKind {
    @SerialName("switch") Switch, @SerialName("select") Select, @SerialName("change") Change, @SerialName("enter") Enter,
    @SerialName("hold") Hold, @SerialName("drive") Drive, @SerialName("wait") Wait
}

@Serializable
enum class Direction { @SerialName("up") Up, @SerialName("down") Down }

// One reusable step. Which details it needs depends on its kind, see TestRules.
@Serializable
data class TestStep(
    @SerialName("step") val kind: StepKind, val item: String? = null, val options: List<String> = emptyList(),
    val direction: Direction? = null, val amount: Double? = null, val label: String? = null,
    val reading: String? = null, val min: Double? = null, val max: Double? = null, val seconds: Int? = null,
    val speeds: List<Int> = emptyList(), val gears: List<Int> = emptyList()
)

@Serializable
enum class CheckKind {
    @SerialName("followsSwitch") FollowsSwitch, @SerialName("onePerOption") OnePerOption, @SerialName("matchesTyped") MatchesTyped,
    @SerialName("followsKnown") FollowsKnown, @SerialName("same") Same
}

// What a meaning predicts for one step. "error" is the largest mean difference that still counts.
@Serializable
data class Expectation(val meaning: String, val during: Int, val check: CheckKind, val reading: String? = null, val error: Double? = null)

@Serializable
data class GuidedTest(val id: String, val condition: Condition, val repeat: Int, val steps: List<TestStep>, val expect: List<Expectation>)

// What the driver can be asked to do. "own" items come from the driver.
@Serializable
data class ActionItem(
    val id: String, val name: String, val steps: List<StepKind>, val conditions: List<Condition>, val options: List<String> = emptyList(),
    val on: String? = null, val off: String? = null, val unit: String? = null, val min: Double? = null, val max: Double? = null,
    val change: Double? = null, val note: String? = null
)

object PlaygroundActions {
    @Serializable private class ListJson(val format: Int, val items: List<ActionItem>)

    val all: List<ActionItem> by lazy {
        val text = checkNotNull(javaClass.getResourceAsStream("/playground-actions.json")).bufferedReader().use { it.readText() }
        Json.decodeFromString<ListJson>(text).also { check(it.format == 1) }.items
    }

    // The driver's own item, for Switch or Select and only while standing. Null when the name or an option is not usable.
    fun own(name: String, options: List<String>): ActionItem? {
        val title = name.trim()
        val cleaned = options.map { it.trim() }
        if (!TestRules.isName(title) || cleaned.any { !TestRules.isName(it) } || cleaned.distinct().size != cleaned.size) return null
        if (cleaned.size == 1 || cleaned.size > TestRules.OPTIONS) return null
        val id = "own" + title.split(Regex("[^A-Za-z0-9]+")).joinToString("") { word -> word.replaceFirstChar { it.uppercase() } }
        return ActionItem(id.take(TestRules.NAME), title, listOf(if (cleaned.isEmpty()) StepKind.Switch else StepKind.Select),
            listOf(Condition.EngineOff, Condition.Idle), cleaned)
    }
}

// Every limit of a test that somebody else designed. They stay in one place, because the first tests in a car correct them.
object TestRules {
    const val NAME = 40
    const val REASON = 200
    const val STEPS = 12
    const val OPTIONS = 8
    const val REPEAT = 10
    const val LONGEST_HOLD = 10
    const val FASTEST = 80
    const val SAFE_RPM = 3_000.0
    private const val LONGEST_WAIT = 900
    private const val HOTTEST = 95.0

    fun isName(text: String) = text.isNotBlank() && text.length <= NAME && text.none { it.isISOControl() }

    // Why a test is refused, in words for the driver. Null when it can be used. "red" is where the red zone begins.
    fun problem(test: GuidedTest, items: List<ActionItem>, red: Double?): String? {
        if (test.steps.isEmpty() || test.steps.size > STEPS) return "A test needs 1 to $STEPS steps"
        if (test.repeat !in 1..REPEAT) return "A test can repeat 1 to $REPEAT times"
        if (test.expect.isEmpty()) return "The test does not say what it expects"
        test.steps.forEachIndexed { index, step -> step(step, test.condition, items, red)?.let { return "Step ${index + 1}: $it" } }
        for (expected in test.expect) {
            val step = test.steps.getOrNull(expected.during) ?: return "An expectation names a step that does not exist"
            expectation(expected, step)?.let { return it }
        }
        return null
    }

    private fun step(step: TestStep, condition: Condition, items: List<ActionItem>, red: Double?): String? {
        val moving = condition == Condition.Moving
        if (moving && step.kind != StepKind.Drive && step.kind != StepKind.Wait) return "nothing may be asked while moving"
        if (!moving && step.kind == StepKind.Drive) return "driving needs the condition moving"
        return when (step.kind) {
            StepKind.Switch, StepKind.Select, StepKind.Change, StepKind.Enter -> item(step, condition, items)
            StepKind.Hold -> hold(step, condition, red)
            StepKind.Drive -> when {
                step.speeds.isEmpty() && step.gears.isEmpty() -> "driving needs speeds or gears to cover"
                step.speeds.any { it !in 1..FASTEST } -> "speeds end at $FASTEST km/h"
                step.gears.any { it !in 1..10 } -> "impossible gear"
                step.seconds != null && step.seconds !in 30..LONGEST_WAIT -> "driving takes 30 to $LONGEST_WAIT seconds"
                else -> null
            }
            StepKind.Wait -> when {
                step.reading == null -> if (step.seconds in 1..LONGEST_WAIT) null else "waiting takes 1 to $LONGEST_WAIT seconds"
                !isKnown(step.reading) -> "\"${shown(step.reading)}\" is not a known reading"
                step.min == null && step.max == null -> "waiting for a reading needs a value"
                step.reading.contains("coolant") && (step.min ?: 0.0) > HOTTEST -> "that is too hot to wait for"
                else -> null
            }
        }
    }

    private fun item(step: TestStep, condition: Condition, items: List<ActionItem>): String? {
        val item = items.find { it.id == step.item } ?: return "\"${shown(step.item)}\" is not in the list of actions"
        if (step.kind !in item.steps) return "${item.name} does not allow this kind of step"
        if (condition !in item.conditions) return "${item.name} is not allowed in this condition"
        if (step.label != null && !isName(step.label)) return "the label is too long"
        return when (step.kind) {
            StepKind.Select -> when {
                step.options.size !in 2..OPTIONS || step.options.distinct().size != step.options.size -> "choose 2 to $OPTIONS different options"
                step.options.any { it !in item.options } -> "${item.name} does not have the option ${shown(step.options.first { it !in item.options })}"
                else -> null
            }
            StepKind.Change -> if (step.direction == null || step.amount == null || step.amount <= 0 || step.amount > (item.change ?: 0.0))
                "${item.name} can change by at most ${item.change ?: 0.0} ${item.unit.orEmpty()}" else null
            else -> null
        }
    }

    private fun hold(step: TestStep, condition: Condition, red: Double?): String? {
        val top = red ?: SAFE_RPM
        return when {
            condition != Condition.Revving -> "holding an engine speed needs the condition revving"
            step.reading != "engine.rpm" -> "only the engine speed can be held"
            step.min == null || step.max == null || step.min < 500 || step.max - step.min < 200 -> "holding needs a range of at least 200 rpm"
            (if (red == null) step.max > top else step.max >= top) -> "the engine speed must stay below ${top.toInt()} rpm"
            step.seconds !in 1..LONGEST_HOLD -> "holding takes 1 to $LONGEST_HOLD seconds"
            else -> null
        }
    }

    private fun expectation(expected: Expectation, step: TestStep): String? {
        if (expected.error != null && !(expected.error.isFinite() && expected.error >= 0)) return "The stated error is impossible"
        val fits = when (expected.check) {
            CheckKind.FollowsSwitch -> step.kind == StepKind.Switch
            CheckKind.OnePerOption -> step.kind == StepKind.Select
            CheckKind.MatchesTyped -> step.kind == StepKind.Enter
            CheckKind.FollowsKnown -> expected.reading != null && (expected.reading == "transmission.gear" || isKnown(expected.reading))
            CheckKind.Same -> true
        }
        return if (fits) null else "A check does not fit its step"
    }

    fun isKnown(id: String) = MeasurementCatalogue.standard.find(id)?.unit != null
    private fun shown(text: String?) = text.orEmpty().filterNot { it.isISOControl() }.take(NAME)
}

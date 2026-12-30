package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.GuidedTest
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.TestStep
import kotlin.math.ceil
import kotlin.random.Random

// Starting values, to be corrected after the first tests in a car.
object TestLimits {
    const val SETTLE_MS = 1_500L
    const val REPLIES = 3
    const val LONGEST_STEP_MS = 10_000L
    const val STANDING_AGE_MS = 3_000L
    const val SWITCH_ROUNDS = 5
    // Used until this adapter was measured.
    const val USUAL_RATE = 5.0
    const val DRIVE_SECONDS = 300
    // The other known readings are asked once a second, so a test that needs them takes longer.
    const val READING_STEP_MS = 5_500L
}

// One instruction. "step" is its place in the test, and "state" what the driver sets: on, off or an option.
data class PlannedStep(val step: Int, val round: Int, val what: TestStep, val state: String, val pauseMs: Long)

// "order" tells two sessions apart. "part" counts from 1 when the blocks did not fit into one run.
class PlannedRun(val test: GuidedTest, val blocks: List<Block>, val steps: List<PlannedStep>, val order: String, val stepMs: Long, val part: Int, val parts: Int)

sealed interface TestPlan {
    class Ready(val runs: List<PlannedRun>) : TestPlan
    class Refused(val reason: String) : TestPlan
}

// Requests a second in a recording. The two speeds share one request.
fun BlockRecording.requestRate(): Double? {
    val asked = requests.filter { !it.wire.startsWith("01") || it.wire == "010C" }.sumOf { it.answers + it.misses }
    return if (durationMs < 5_000 || asked < 20) null else asked * 1000.0 / durationMs
}

// Turns a test of a reply into runs for this car and adapter. "before" holds the orders that were already used.
// "invented" names blocks of the experiment, with the real one to ask instead, or null when standard readings are enough.
class TestPlanner(private val offered: List<Block>, private val rate: Double = TestLimits.USUAL_RATE, private val invented: Map<String, String?> = emptyMap()) {
    private fun real(name: String): String? = if (name in invented) invented[name]?.let(::real) else name

    fun plan(test: GuidedTest, findings: Findings, before: List<String>): TestPlan {
        val tested = test.expect.mapNotNull { findings.meaning(it.meaning)?.first?.place }.map { it.block }.distinct()
        if (tested.isEmpty()) return TestPlan.Refused("The meanings of this test were removed.")
        test.steps.mapNotNull { it.reading }.find { it !in PollingDemand.compared }?.let { return TestPlan.Refused("A test cannot wait for $it.") }
        val byName = offered.associateBy { "${it.ecu}/${it.request.wire}" }
        val needed = tested.mapNotNull(::real).distinct().map { byName[it] ?: return TestPlan.Refused("This car does not offer block ${it.substringAfter('/')} now.") }
        val most = most(test.condition)
        if (most < 1) return TestPlan.Refused("The adapter answers too slowly for this test.")
        val rivals = findings.values.mapNotNull { real(it.place.block) }.distinct().mapNotNull { byName[it] }.filter { it !in needed }
        val others = offered.filter { it !in needed && it !in rivals }
        val parts = needed.chunked(most).ifEmpty { listOf(emptyList()) }
        val shortest = if (tested.any { real(it) == null }) TestLimits.READING_STEP_MS else 0
        return TestPlan.Ready(parts.mapIndexed { index, part ->
            // More blocks find more rivals, but each one makes every step longer.
            val blocks = (part + rivals + others).take(if (test.condition == Condition.Moving) maxOf(part.size, most) else maxOf(part.size, minOf(most, USUAL_BLOCKS)))
            val steps = order(test, before)
            PlannedRun(test, blocks, steps, name(steps), maxOf(stepMs(blocks.size), shortest), index + 1, parts.size)
        })
    }

    // How many blocks still give enough replies.
    private fun most(condition: Condition) = if (condition == Condition.Moving) (rate / 1.0 - 1).toInt()
        else ((TestLimits.LONGEST_STEP_MS - TestLimits.SETTLE_MS) / 1000.0 * rate / TestLimits.REPLIES - 1).toInt()

    private fun stepMs(blocks: Int) = (TestLimits.SETTLE_MS + ceil(TestLimits.REPLIES * (blocks + 1) * 1000 / rate).toLong()).coerceAtMost(TestLimits.LONGEST_STEP_MS)

    // The first session follows the reply. Later ones mix the steps, the options and the pauses, because a value that only
    // changes with time would pass the same order twice.
    private fun order(test: GuidedTest, before: List<String>): List<PlannedStep> {
        var attempt = 0
        while (true) {
            val random = Random(test.id.hashCode() * 31 + before.size * 97 + attempt)
            val steps = steps(test, random, mixed = before.isNotEmpty())
            if (name(steps) !in before || ++attempt > 20) return steps
        }
    }

    private fun steps(test: GuidedTest, random: Random, mixed: Boolean) = buildList {
        for (round in 0 until rounds(test)) {
            val indices = test.steps.indices.toList()
            // Changing and typing belong together, so those tests keep their order.
            val free = test.steps.all { it.kind == StepKind.Switch || it.kind == StepKind.Select }
            for (index in if (mixed && free) indices.shuffled(random) else indices) {
                val step = test.steps[index]
                val states = when (step.kind) {
                    StepKind.Switch -> if (mixed && round == 0 && random.nextBoolean()) listOf("off", "on", "off") else listOf("on", "off")
                    StepKind.Select -> if (mixed || round > 0) step.options.shuffled(random) else step.options
                    else -> listOf("")
                }
                for (state in states) add(PlannedStep(index, round, step, state, random.nextLong(0, 5) * 400))
            }
        }
    }

    private fun rounds(test: GuidedTest) = when {
        test.condition == Condition.Moving || test.steps.any { it.kind == StepKind.Change } -> 1
        test.steps.any { it.kind == StepKind.Switch } -> maxOf(test.repeat, TestLimits.SWITCH_ROUNDS)
        test.steps.any { it.kind == StepKind.Select } -> maxOf(test.repeat, 2)
        else -> test.repeat
    }

    private fun name(steps: List<PlannedStep>) = steps.joinToString(" ") { "${it.step}${it.state}+${it.pauseMs / 400}" }
    private companion object { const val USUAL_BLOCKS = 5 }
}

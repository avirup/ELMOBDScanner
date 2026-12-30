package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.*
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.*

class GuidedTestTest {
    private fun block(item: Int, bytes: Int = 8) = Block(Protocol.Can11Fast, "7E8", RequestItem(0x21, item), bytes)
    private fun place(byte: Int, width: Int = 8, bit: Int = 0, wire: String = "2103") = ValuePlace("7E8", wire, byte * 8 + bit, width)
    private val beam = Meaning("beam", "High beam", 60)
    private val wrong = Meaning("fan", "Cooling fan", 80)
    private val findings = Findings("one", listOf(FoundValue(place(0, 1, 7), listOf(beam, Meaning("fog", "Fog light", 20))), FoundValue(place(1), listOf(wrong)),
        FoundValue(place(2), listOf(Meaning("blower", "Blower speed", 50)))))
    private val switch = GuidedTest("t1", Condition.Idle, 3, listOf(TestStep(StepKind.Switch, "highBeam")),
        listOf(Expectation("beam", 0, CheckKind.FollowsSwitch), Expectation("fan", 0, CheckKind.FollowsSwitch)))
    private fun planned(test: GuidedTest = switch, before: List<String> = emptyList(), rate: Double = 6.0, blocks: List<Block> = listOf(block(3))) =
        assertIs<TestPlan.Ready>(TestPlanner(blocks, rate).plan(test, findings, before)).runs

    @Test fun aSwitchGetsFiveRoundsAndEnoughTime() {
        val run = planned().single()
        assertEquals(listOf("on", "off"), run.steps.take(2).map { it.state })
        assertEquals(10, run.steps.size)
        // Settling, then three replies of the block and of the two speeds.
        assertEquals(2_500L, run.stepMs)
    }

    @Test fun aSecondSessionHasAnotherOrder() {
        val select = GuidedTest("t2", Condition.Idle, 3, listOf(TestStep(StepKind.Select, "blower", listOf("0", "1", "2")), TestStep(StepKind.Switch, "highBeam")), listOf(Expectation("blower", 0, CheckKind.OnePerOption)))
        for (test in listOf(switch, select)) {
            val orders = mutableListOf<String>()
            repeat(4) { orders += planned(test, orders).single().order }
            assertEquals(4, orders.distinct().size)
        }
    }

    @Test fun aSlowAdapterGetsFewerBlocksAndLongerSteps() {
        val ten = (3..12).map { block(it) }
        val fast = planned(rate = 6.0, blocks = ten).single()
        val slow = planned(rate = 2.0, blocks = ten).single()
        assertTrue(slow.stepMs > fast.stepMs || slow.blocks.size < fast.blocks.size)
        assertTrue(slow.stepMs <= TestLimits.LONGEST_STEP_MS)
        assertEquals(block(3), slow.blocks.first())
        assertIs<TestPlan.Refused>(TestPlanner(ten, 0.3).plan(switch, findings, emptyList()))
        assertIs<TestPlan.Refused>(TestPlanner(listOf(block(9)), 6.0).plan(switch, findings, emptyList()))

        // Many tested blocks are split.
        val wide = Findings("one", (3..12).map { FoundValue(place(0, wire = "21%02X".format(it)), listOf(Meaning("m$it", "Value"))) })
        val test = switch.copy(expect = (3..12).map { Expectation("m$it", 0, CheckKind.FollowsSwitch) })
        val runs = assertIs<TestPlan.Ready>(TestPlanner(ten, 2.0).plan(test, wide, emptyList())).runs
        assertTrue(runs.size > 1)
        assertEquals(ten.toSet(), runs.flatMap { it.blocks }.toSet())
    }

    @Test fun missingSpeedIsNeverStanding() {
        fun ok(condition: Condition, rpm: Double?, speed: Double?, started: Boolean = false) = TestConditions.problem(condition, CarNow(rpm, speed), started) == null
        assertFalse(ok(Condition.Idle, 850.0, null))
        assertFalse(ok(Condition.EngineOff, null, 0.0))
        assertTrue(ok(Condition.EngineOff, 0.0, 0.0))
        assertFalse(ok(Condition.EngineOff, 850.0, 0.0))
        assertTrue(ok(Condition.Idle, 850.0, 0.0))
        assertFalse(ok(Condition.Idle, 2_500.0, 0.0))
        assertFalse(ok(Condition.Idle, 850.0, 3.0, started = true))
        assertTrue(ok(Condition.Revving, 2_500.0, 0.0))
        // A moving test starts while standing.
        assertFalse(ok(Condition.Moving, 2_000.0, 30.0))
        assertTrue(ok(Condition.Moving, 2_000.0, 30.0, started = true))
        assertTrue(ok(Condition.Moving, null, null, started = true))
    }

    @Test fun theRunnerWaitsForTheDriverAndForEnoughReplies() {
        val run = planned().single()
        val runner = StepRunner(run)
        var at = 0L
        fun tick(ms: Long, answering: Boolean = true, problem: String? = null) = repeat((ms / 200).toInt()) {
            at += 200
            if (answering && at % 400 == 0L) runner.heard(at, run.blocks)
            runner.tick(at, emptyMap(), problem)
        }
        // A late driver changes nothing.
        tick(30_000)
        assertEquals(StepPhase.Asking, runner.view(at).phase)
        assertTrue(runner.confirm(at))
        assertFalse(runner.confirm(at))
        tick(1_000)
        assertEquals(StepPhase.Measuring, runner.view(at).phase)
        assertTrue(runner.records.isEmpty())
        tick(5_000)
        assertEquals(1, runner.records.size)
        assertTrue(runner.records.single().let { it.endMs - it.confirmedMs >= run.stepMs })

        // Without replies the step gets longer, up to its limit.
        runner.confirm(at)
        tick(6_000, answering = false)
        assertEquals(1, runner.records.size)
        tick(4_200, answering = false)
        assertEquals(2, runner.records.size)

        // A lost condition starts the step again.
        runner.confirm(at)
        tick(1_000)
        tick(1_000, problem = "The car must stand still.")
        assertEquals(StepPhase.Paused, runner.view(at).phase)
        assertFalse(runner.confirm(at))
        tick(20_000)
        assertEquals(StepPhase.Asking, runner.view(at).phase)
        assertEquals(2, runner.records.size)
        while (!runner.over) { runner.confirm(at); tick(5_000) }
        assertEquals(run.steps.map { it.state }, runner.records.map { it.state })
        assertEquals(StepPhase.Done, runner.view(at).phase)
    }

    @Test fun holdingAndTypingNeedTheRightValue() {
        val test = GuidedTest("t3", Condition.Revving, 1, listOf(TestStep(StepKind.Hold, reading = ENGINE_SPEED, min = 2_000.0, max = 2_500.0, seconds = 3)), listOf(Expectation("beam", 0, CheckKind.Same)))
        val runner = StepRunner(planned(test).single())
        var at = 0L
        fun tick(rpm: Double, ms: Long) = repeat((ms / 200).toInt()) { at += 200; runner.tick(at, mapOf(ENGINE_SPEED to rpm), null) }
        tick(900.0, 2_000)
        assertFalse(runner.confirm(at))
        tick(2_200.0, 2_000)
        tick(3_100.0, 1_000)
        assertTrue(runner.records.isEmpty())
        tick(2_200.0, 5_000)
        assertTrue(runner.over)

        val enter = StepRunner(planned(GuidedTest("t4", Condition.EngineOff, 1, listOf(TestStep(StepKind.Enter, "fuelLevel")), listOf(Expectation("beam", 0, CheckKind.MatchesTyped)))).single())
        enter.tick(200, emptyMap(), null)
        assertFalse(enter.confirm(200))
        assertTrue(enter.confirm(400, 45.0))
        enter.tick(12_000, emptyMap(), null)
        assertEquals(45.0, enter.records.single().typed)
    }

    // A driver that does everything a second late, and a block with known answers: bit 7 of byte 0 is the high beam, byte 1
    // counts time, byte 2 is the blower, byte 3 noise and byte 4 a load that rises with the beam when "rival" is set.
    private fun play(run: PlannedRun, rival: Boolean = false, seed: Int = 1, beamWorks: (Int) -> Boolean = { true }): Pair<List<StepRecord>, List<RecordedReply>> {
        val random = Random(seed)
        val records = mutableListOf<StepRecord>()
        val replies = mutableListOf<RecordedReply>()
        var at = 0L
        var beam = 0
        var blower = 0
        fun read(until: Long) {
            while (at < until) {
                val raw = listOf(beam, (at / 7_000 % 200).toInt(), blower * 40, random.nextInt(256), 60 + (if (rival) beam * 30 else 0) + random.nextInt(3), 0, 0, 0)
                replies += RecordedReply(1, at, at + 90, "7E8", "2103", TripOutcome.Value, raw)
                replies += RecordedReply(1, at + 150, at + 240, "7E8", "010C", TripOutcome.Value, (850 * 4 + random.nextInt(60)).let { listOf(it / 256, it % 256) })
                at += random.nextLong(280, 420)
            }
        }
        for (step in run.steps) {
            val start = at
            read(at + 1_000)
            if (step.what.item == "highBeam") beam = if (step.state == "on" && beamWorks(step.round)) 1 else 0
            if (step.what.item == "blower") blower = step.state.toInt()
            val confirmed = at
            read(at + run.stepMs + step.pauseMs)
            records += StepRecord(step.step, step.round, step.state, start, confirmed, at)
        }
        return records to replies
    }
    private fun judge(run: PlannedRun, played: Pair<List<StepRecord>, List<RecordedReply>>, session: String = "s1", on: Findings = findings) =
        TestJudge(run.test, played.first, played.second).judge(on, session, run.order, session.hashCode().toLong())

    @Test fun theRightMeaningBeatsTheWrongOne() {
        val run = planned().single()
        val results = judge(run, play(run))
        val right = results.getValue("beam").single()
        assertEquals(Outcome.Passed, right.outcome, right.note)
        assertEquals(5, right.clean)
        assertTrue(right.rivals.isEmpty(), "${right.rivals}")
        assertNotEquals(Outcome.Passed, results.getValue("fan").single().outcome)
        // It worked only now and then.
        assertEquals(Outcome.Mixed, judge(run, play(run) { it % 2 == 0 }).getValue("beam").single().outcome)
        assertEquals(Outcome.Failed, judge(run, play(run) { false }).getValue("beam").single().outcome)
    }

    @Test fun aRivalIsNamedAndKeepsTheFindingPossible() {
        val run = planned().single()
        val with = findings.with(judge(run, play(run, rival = true)), "s1")
        val value = with.meaning("beam")!!
        val rivals = value.second.results.single().rivals
        assertTrue(rivals.isNotEmpty() && rivals.all { it.byte == 4 }, "$rivals")
        val found = score(value.second, value.first)
        assertEquals(Level.Possible, found.level)
        assertEquals(maxOf(40, 68 - 10 * rivals.size), found.points)
    }

    @Test fun twoSessionsInAnotherOrderMakeItLikely() {
        val first = planned().single()
        val second = planned(before = listOf(first.order)).single()
        val once = findings.with(judge(first, play(first)), "s1")
        val twice = once.with(judge(second, play(second, seed = 2), "s2"), "s2")
        assertEquals(twice, twice.with(judge(second, play(second, seed = 2), "s2"), "s2"))
        fun of(all: Findings) = all.meaning("beam")!!.let { score(it.second, it.first) }
        assertEquals(68, of(once).points)
        assertEquals(Level.Likely, of(twice).level)
        assertEquals(90, of(twice).points)
        // The same order again is no second session.
        val again = once.with(judge(first, play(first, seed = 3), "s3"), "s3")
        assertEquals(Level.Possible, of(again).level)
    }

    @Test fun optionsAndStandingStillAreJudged() {
        val test = GuidedTest("t5", Condition.Idle, 3, listOf(TestStep(StepKind.Select, "blower", listOf("0", "1", "2"))),
            listOf(Expectation("blower", 0, CheckKind.OnePerOption), Expectation("beam", 0, CheckKind.Same)))
        val run = planned(test).single()
        val results = judge(run, play(run))
        assertEquals(Outcome.Passed, results.getValue("blower").single().outcome)
        assertEquals(Outcome.Passed, results.getValue("beam").single().outcome)
        // The blower itself does not stay the same.
        val other = run.test.copy(expect = listOf(Expectation("blower", 0, CheckKind.Same)))
        val (steps, replies) = play(run)
        assertEquals(Outcome.Failed, TestJudge(other, steps, replies).judge(findings, "s", "o", 1).getValue("blower").single().outcome)
    }

    @Test fun aGapOrTooFewRepliesProveNothing() {
        val run = planned().single()
        val (steps, replies) = play(run)
        val thin = replies.filterIndexed { index, _ -> index % 12 == 0 }
        assertEquals(Outcome.Unclear, TestJudge(run.test, steps, thin).judge(findings, "s", "o", 1).getValue("beam").single().outcome)
        // The test ended after two rounds.
        assertEquals(Outcome.Unclear, TestJudge(run.test, steps.take(4), replies).judge(findings, "s", "o", 1).getValue("beam").single().outcome)
        // Its block was not read at all.
        assertTrue(TestJudge(run.test, steps, replies.filter { it.wire != "2103" }).judge(findings, "s", "o", 1).isEmpty())
    }

    @Test fun typedValuesNeedAFormulaOrThreeEntries() {
        val step = TestStep(StepKind.Enter, "fuelLevel")
        fun run(entries: List<Pair<Double, Int>>, formula: Double?): Outcome {
            val steps = entries.mapIndexed { i, (typed, _) -> StepRecord(0, i, "", i * 10_000L, i * 10_000L, i * 10_000L + 8_000, typed) }
            val replies = entries.flatMapIndexed { i, (_, raw) -> (0 until 20).map { RecordedReply(1, i * 10_000L + it * 400, i * 10_000L + it * 400 + 90, "7E8", "2103", TripOutcome.Value, listOf(raw, 0, 0)) } }
            val level = Findings("one", listOf(FoundValue(place(0), listOf(Meaning("fuel", "Fuel level", factor = formula, unit = "%".takeIf { formula != null })))))
            return TestJudge(GuidedTest("t", Condition.EngineOff, 1, listOf(step), listOf(Expectation("fuel", 0, CheckKind.MatchesTyped))), steps, replies)
                .judge(level, "s", "o", 1).getValue("fuel").single().outcome
        }
        val good = listOf(20.0 to 40, 50.0 to 100, 80.0 to 160)
        assertEquals(Outcome.Unclear, run(good.take(2), null))
        assertEquals(Outcome.Passed, run(good, null))
        assertEquals(Outcome.Passed, run(good.take(2), 0.5))
        assertEquals(Outcome.Failed, run(good.take(2), 3.0))
        assertEquals(Outcome.Failed, run(listOf(20.0 to 40, 50.0 to 40, 80.0 to 40), null))
    }

    @Test fun aGearIsToldFromARatio() {
        val ratios = listOf(125.0, 70.0, 46.0, 34.0, 28.0)
        val drive = SimulatedDrive(ratios, 4).run(14)
        fun judge(code: (DriveMoment) -> Int): CheckResult {
            val replies = drive.filterIndexed { i, _ -> i % 2 == 0 }.flatMap { m ->
                val at = (m.at * 1_000).toLong()
                val rpm = (m.rpm * 4).roundToInt()
                listOf(RecordedReply(1, at, at + 60, "7E8", "010C", TripOutcome.Value, listOf(rpm / 256, rpm % 256)), RecordedReply(1, at, at + 60, "7E8", "010D", TripOutcome.Value, listOf(m.speed.toInt())),
                    RecordedReply(1, at + 80, at + 140, "7E8", "2103", TripOutcome.Value, listOf(code(m).coerceIn(0, 255))))
            }
            val test = GuidedTest("t", Condition.Moving, 1, listOf(TestStep(StepKind.Drive, gears = listOf(1, 2, 3))), listOf(Expectation("gear", 0, CheckKind.FollowsKnown, GEAR)))
            val gear = Findings("one", listOf(FoundValue(place(0), listOf(Meaning("gear", "Gear")))))
            return TestJudge(test, listOf(StepRecord(0, 0, "", 0, 0, replies.last().sentMs)), replies, ratios).judge(gear, "s", "o", 1).getValue("gear").single()
        }
        fun near(m: DriveMoment) = if (m.speed < 5) 0 else ratios.indexOfFirst { kotlin.math.abs(m.rpm / m.speed / it - 1) < 0.08 } + 1
        // The ECU knows the gear, and shows one fixed code while nothing matches.
        val real = judge(::near)
        assertEquals(Outcome.Passed, real.outcome, real.note)
        assertFalse(real.open)
        // Only a ratio.
        val ratio = judge { if (it.speed < 1) 255 else (it.rpm / it.speed).toInt() }
        assertTrue(ratio.outcome != Outcome.Passed || ratio.open, "${ratio.outcome} ${ratio.note}")
    }
}

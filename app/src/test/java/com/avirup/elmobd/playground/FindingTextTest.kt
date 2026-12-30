package com.avirup.elmobd.playground

import com.avirup.elmobd.engine.Level
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.PlannedStep
import com.avirup.elmobd.vehicles.*
import kotlin.test.*

class FindingTextTest {
    private val place = ValuePlace("7E8", "2103", 7, 1)
    private fun result(session: String, order: String, outcome: Outcome = Outcome.Passed, at: Long = 1) =
        CheckResult("t", session, at, order, CheckKind.FollowsSwitch, outcome, 5, 5)
    private val beam = Meaning("beam", "High beam", 60, results = listOf(result("s1", "a"), result("s2", "b")))
    private val value = FoundValue(place, listOf(Meaning("fan", "Fan", 90), beam))
    private val switch = TestStep(StepKind.Switch, "highBeam")
    private fun run(condition: Condition, parts: Int = 1) =
        PlannedRun(GuidedTest("t", condition, 1, listOf(switch), emptyList()), emptyList(), listOf(PlannedStep(0, 0, switch, "off", 0)), "a", 3_000, 1, parts)

    @Test fun evidenceGoesBeforeTheOpinionOfTheLlm() {
        val ranked = value.ranked()
        assertEquals("beam", ranked.first().first.id)
        assertEquals("Likely · 90", ranked.first().second.text)
        assertEquals("Idea · 39", ranked.last().second.text)
    }

    @Test fun onlyAKnownFindingIsOnTheMap() {
        val found = Findings("one", listOf(value))
        assertTrue(found.promoted("7E8").isEmpty())
        val promoted = found.change("beam") { it.copy(promoted = true) }
        assertEquals("High beam", promoted.promoted("7E8").single().second.name)
        assertTrue(promoted.promoted("7E9").isEmpty())
        val against = promoted.change("beam") { it.copy(results = it.results + result("s3", "c", Outcome.Failed, 2)) }
        assertTrue(against.promoted("7E8").isEmpty())
        assertNotEquals(Level.Known, against.values.single().ranked().first { it.first.id == "beam" }.second.level)
    }

    @Test fun aStepIsOneInstruction() {
        assertEquals("Turn the high beam OFF", run(Condition.Idle).steps.single().instruction(PlaygroundActions.all))
        assertEquals("Set the blower to 2", PlannedStep(0, 0, TestStep(StepKind.Select, "blower", listOf("1", "2")), "2", 0).instruction(PlaygroundActions.all))
    }

    @Test fun theDriverKnowsWhatToExpectBeforeTheStart() {
        assertTrue(run(Condition.Idle).hints(0, PlaygroundActions.all, 6.0).any { "stand still" in it })
        assertTrue(run(Condition.Moving).hints(0, PlaygroundActions.all, 6.0).any { "except Stop" in it })
        assertTrue(run(Condition.Idle, 2).hints(0, PlaygroundActions.all, 6.0).any { "part 1 of 2" in it })
        assertFalse(run(Condition.Idle).hints(0, PlaygroundActions.all, 6.0).any { "order is different" in it })
        assertTrue(run(Condition.Idle).hints(1, PlaygroundActions.all, 6.0).any { "order is different" in it })
    }
}

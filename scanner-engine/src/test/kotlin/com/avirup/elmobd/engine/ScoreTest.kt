package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.*
import kotlin.test.*

// One test for each row of the scoring table.
class ScoreTest {
    private val place = ValuePlace("7E8", "2103", 7, 1)
    private fun result(session: String = "s1", order: String = "a", clean: Int = 5, outcome: Outcome = Outcome.Passed, check: CheckKind = CheckKind.FollowsSwitch,
                       rivals: List<ValuePlace> = emptyList(), at: Long = 1, open: Boolean = false) =
        CheckResult("t", session, at, order, check, outcome, clean, 5, rivals, open = open)
    private fun meaning(vararg results: CheckResult, probability: Int = 60, origin: Origin = Origin.Llm) = Meaning("a", "High beam", probability, origin = origin, results = results.toList())
    private fun of(meaning: Meaning, vararg others: Meaning) = score(meaning, FoundValue(place, listOf(meaning) + others))

    @Test fun aGuessStaysAnIdea() {
        assertEquals(30, of(meaning()).points)
        assertEquals(39, of(meaning(probability = 100)).points)
        assertEquals(Level.Idea, of(meaning(probability = 100)).level)
        assertEquals(35, of(meaning(origin = Origin.File)).points)
        assertEquals(40, of(meaning(origin = Origin.Maker)).points)
        assertEquals(Level.Possible, of(meaning(origin = Origin.Maker)).level)
    }

    @Test fun oneSessionIsAtMostPossible() {
        assertEquals(68, of(meaning(result())).points)
        assertEquals(74, of(meaning(result(clean = 10))).points)
        assertEquals(Level.Possible, of(meaning(result(clean = 10))).level)
    }

    @Test fun severalSessionsMustDifferInTheirOrder() {
        assertEquals(90, of(meaning(result(), result("s2", "b"))).points)
        assertEquals(95, of(meaning(result(), result("s2", "b"), result("s3", "c"))).points)
        assertEquals(68, of(meaning(result(), result("s2", "a"))).points)
    }

    @Test fun rivalsCostPointsUntilTheyAreSeparated() {
        val rival = place.copy(bit = 40)
        assertEquals(58, of(meaning(result(rivals = listOf(rival)))).points)
        assertEquals(40, of(meaning(result(rivals = List(8) { place.copy(bit = 40 + it) }))).points)
        val still = of(meaning(result(rivals = listOf(rival)), result("s2", "b", rivals = listOf(rival))))
        assertEquals(Level.Possible, still.level)
        assertEquals(Level.Likely, of(meaning(result(rivals = listOf(rival)), result("s2", "b"))).level)
    }

    @Test fun anotherMeaningThatFitsKeepsItPossible() {
        val twice = arrayOf(result(), result("s2", "b"))
        val other = Meaning("b", "Fog light", 20, results = listOf(result()))
        assertEquals(Level.Possible, of(meaning(*twice), other).level)
        assertEquals(Level.Likely, of(meaning(*twice), other.copy(results = listOf(result(), result("s3", "c", outcome = Outcome.Failed)))).level)
        assertEquals(Level.Possible, of(meaning(result(open = true), result("s2", "b", open = true))).level)
    }

    @Test fun unclearChangesNothingAndFailingRulesOut() {
        for (outcome in listOf(Outcome.Mixed, Outcome.Unclear, Outcome.Coincidence)) assertEquals(30, of(meaning(result(outcome = outcome, clean = 2))).points, "$outcome")
        assertEquals(Level.RuledOut, of(meaning(result(outcome = Outcome.Failed, clean = 0))).level)
        assertEquals(Level.RuledOut, of(meaning().copy(contradicted = true)).level)
        // Staying the same is no proof.
        assertEquals(30, of(meaning(result(check = CheckKind.Same))).points)
        assertEquals(40, of(meaning(result(), result("s2", "b"), result("s3", "c", outcome = Outcome.Failed))).points)
    }

    @Test fun aPromotedFindingIsKnownUntilItIsContradicted() {
        val good = meaning(result(), result("s2", "b", at = 2)).copy(promoted = true)
        assertEquals(Level.Known, of(good).level)
        assertEquals(Level.Possible, of(good.copy(results = good.results + result("s3", "c", outcome = Outcome.Failed, at = 3))).level)
    }

    @Test fun everyScoreSaysWhy() {
        for (one in listOf(meaning(), meaning(result()), meaning(result(outcome = Outcome.Failed)), meaning(result(), result("s2", "b")))) assertTrue(of(one).reasons.isNotEmpty())
        assertNotNull(of(meaning(result())).next)
    }

    @Test fun resultsThatProveNothingNeverPushOutAClearOne() {
        fun Findings.tested(at: Int, outcome: Outcome, check: CheckKind = CheckKind.FollowsSwitch) =
            with(mapOf("a" to listOf(result("s$at", "$at", outcome = outcome, check = check, at = at.toLong()))), "s$at")
        val promoted = Findings("one", listOf(FoundValue(place, listOf(meaning().copy(promoted = true)))))
        var found = promoted.tested(1, Outcome.Passed).tested(2, Outcome.Failed)
        for (at in 3..40) found = if (at % 2 == 0) found.tested(at, Outcome.Passed, CheckKind.Same) else found.tested(at, Outcome.Unclear)
        assertTrue(found.known.isEmpty())
        // The two clear results and the newest of the others, still in their order.
        assertEquals(listOf(1L, 2L) + (23L..40L), found.values.single().meanings.single().results.map { it.at })
        // Only newer clear results replace a clear one.
        for (at in 41..60) found = found.tested(at, Outcome.Passed)
        assertEquals((41L..60L).toList(), found.values.single().meanings.single().results.map { it.at })
        assertEquals(1, found.known.size)
    }
}

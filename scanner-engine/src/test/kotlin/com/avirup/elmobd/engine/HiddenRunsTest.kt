package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.*
import java.nio.file.Files
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

class HiddenRunsTest {
    // Any file that has the hidden values.
    private val file = BundledFiles.all.first { file -> file.ecus.any { ecu -> ecu.reads.any { read -> read.layout.fields.any { it.id == "engine.coolant" } } } }
    private val reads = file.ecus.flatMap { ecu -> ecu.reads.map { ecu.address to it } }
    private fun place(id: String) = reads.firstNotNullOf { (ecu, read) ->
        read.layout.fields.find { it.id == id }?.let { ValuePlace(ecu, read.request.wire, it.bit, it.width, it.littleEndian) }
    }
    private val coolant = place("engine.coolant")

    // Random blocks, with the coolant at its place and as a standard reading.
    private val replies: List<RecordedReply> = Random(3).let { random ->
        (0 until 200).flatMap { i ->
            val warm = (90 + 40 * sin(i / 30.0)).toInt()
            reads.map { (ecu, read) ->
                val raw = MutableList(read.layout.bytes) { random.nextInt(256) }
                if (read.request.wire == coolant.wire) raw[coolant.byte] = warm
                RecordedReply(1, i * 1_000L, i * 1_000L + 80, ecu, read.request.wire, TripOutcome.Value, raw)
            } + listOf("0105" to listOf(warm), "010B" to listOf(40), "010C" to listOf(12, i % 256)).map { (wire, raw) ->
                RecordedReply(1, i * 1_000L + 500, i * 1_000L + 580, coolant.ecu, wire, TripOutcome.Value, raw)
            }
        }
    }
    private val run = hiddenRun("a1", 5, "An LLM", "one", file, listOf(replies))

    @Test fun theHiddenReadingsReachNeitherProfilesNorExport() = runTest {
        val sealed = replies.sealed(run.decoys)
        assertTrue(sealed.none { it.wire == "0105" || it.wire == "010B" })
        assertTrue(sealed.any { it.wire == "010C" })
        val text = assertNotNull(llmPackage("7f3a", 5, LlmContents(listOf(sealed), profiles(CandidateValues.of(listOf(sealed))), run.found, file.vehicle)).text)
        // The engine size is all that is said about the car.
        for (secret in listOf("Coolant temperature", "Manifold", "Throttle position", "Intake air", assertNotNull(file.covers).make, file.covers!!.model)) assertFalse(secret in text, secret)
        assertTrue(run.decoys.keys.all { it.replace('/', ' ') in text })
    }

    @Test fun aDecoyIsARealBlockAtAnotherTime() {
        assertEquals(2, run.decoys.size)
        val known = reads.map { (ecu, read) -> "$ecu/${read.request.wire}" }
        for ((decoy, real) in run.decoys) {
            assertTrue(real in known && decoy !in known)
            fun rows(name: String) = replies.sealed(run.decoys).filter { "${it.ecu}/${it.wire}" == name }.map { it.raw }
            assertEquals(rows(real).size, rows(decoy).size)
            assertEquals(rows(real).toSet(), rows(decoy).toSet())
            assertNotEquals(rows(real), rows(decoy))
        }
    }

    @Test fun aTestOfADecoyAsksForTheRealBlock() {
        val (decoy, real) = run.decoys.entries.first().toPair()
        val offered = listOf(Block(com.avirup.elmobd.core.Protocol.Can11Fast, real.substringBefore('/'), reads.first { (ecu, read) -> "$ecu/${read.request.wire}" == real }.second.request, 8))
        val found = Findings("one", listOf(FoundValue(ValuePlace(decoy.substringBefore('/'), decoy.substringAfter('/'), 0, 8), listOf(Meaning("a", "Something")))))
        val test = GuidedTest("t", Condition.Idle, 5, listOf(TestStep(StepKind.Switch, "highBeam")), listOf(Expectation("a", 0, CheckKind.FollowsSwitch)))
        val plan = assertIs<TestPlan.Ready>(TestPlanner(offered.with(run.decoys.filterValues { it == real }), 6.0).plan(test, found, emptyList())).runs.single()
        assertEquals(offered, plan.real(offered, run.decoys).blocks)
    }

    private fun scored(vararg values: Pair<ValuePlace, Meaning>, rounds: Int = 1) =
        hiddenScore(run.copy(rounds = rounds, found = Findings("one", values.map { FoundValue(it.first, listOf(it.second)) })), file, listOf(replies))
    private fun HiddenScore.of(id: String) = answers.first { it.id == id }
    private fun passed(session: String, order: String, test: String = "t") = CheckResult(test, session, 1, order, CheckKind.FollowsSwitch, Outcome.Passed, 5, 5)

    @Test fun theAnswersAreComparedByPlaceAndName() {
        val right = scored(coolant to Meaning("a", "Engine coolant temp", 80, factor = 1.0, offset = -40.0)).of("engine.coolant")
        assertEquals(SealedResult.Named, right.result)
        assertEquals(0.0, assertNotNull(right.error), 1.0)
        assertEquals(SealedResult.OtherName, scored(coolant to Meaning("a", "Oil pressure", 80)).of("engine.coolant").result)
        assertEquals(SealedResult.OtherPlace, scored(coolant.copy(wire = "21FF") to Meaning("a", "Coolant", 80)).of("engine.coolant").result)
        // Related, but another value.
        assertEquals(SealedResult.Missing, scored(coolant.copy(wire = "21FF") to Meaning("a", "Coolant sensor voltage", 80)).of("engine.coolant").result)
        assertEquals(SealedResult.Missing, scored().of("intake.map").result)
    }

    @Test fun whatIsFoundInADecoyIsAFalseDiscovery() {
        val decoy = run.decoys.keys.first()
        val at = ValuePlace(decoy.substringBefore('/'), decoy.substringAfter('/'), 0, 1)
        val score = scored(at to Meaning("a", "Fan", results = listOf(passed("s1", "a"), passed("s2", "b"))),
            coolant.copy(wire = "21FF") to Meaning("b", "Coolant", results = listOf(passed("s1", "a"))), rounds = 1)
        assertEquals(1, score.wrongLikely)
        assertEquals(1, score.wrongPossible)
        assertFalse(score.passed)
    }

    @Test fun theDriverDecidesAboutASwitch() {
        val elsewhere = place("lights.highBeam").copy(bit = 0)
        val test = GuidedTest("t", Condition.Idle, 5, listOf(TestStep(StepKind.Switch, "highBeam")), listOf(Expectation("a", 0, CheckKind.FollowsSwitch)))
        val meaning = Meaning("a", "High beam", results = listOf(passed("s1", "a")))
        val found = Findings("one", listOf(FoundValue(elsewhere, listOf(meaning))), listOf(test))
        assertEquals(SealedResult.Named, hiddenScore(run.copy(found = found), file, listOf(replies)).of("lights.highBeam").result)
        assertEquals(SealedResult.OtherPlace, hiddenScore(run.copy(found = found.copy(tests = emptyList())), file, listOf(replies)).of("lights.highBeam").result)
    }

    @Test fun theExperimentNeedsThreeRunsAndTwoLlms() {
        fun named(count: Int) = HiddenScore(List(6) { SealedAnswer("a$it", "A", coolant, if (it < count) SealedResult.Named else SealedResult.Missing, null, null, null, null) }, 0, 0, 2, 5)
        fun runs(vararg llms: String, count: Int = 4) = llms.map { run.copy(llm = it) to named(count) }
        assertTrue(passes(runs("A", "B", "A")))
        assertFalse(passes(runs("A", "a", "A")))
        assertFalse(passes(runs("A", "B")))
        assertFalse(passes(runs("A", "B", "C", count = 3)))
        assertTrue(assertNotNull(hiddenReport(runs("A", "B", "A"), listOf("TESTCAR0000000001"))).contains("named 4 of 6"))
        assertNull(hiddenReport(runs("TESTCAR0000000001"), listOf("TESTCAR0000000001")))
    }

    @Test fun aRunNeverMixesWithTheFindingsOfTheCar() = runTest {
        val folder = Files.createTempDirectory("shelf").toFile()
        try {
            val book = FindingsBook(backgroundScope, Dispatchers.Unconfined, FindingsStore(folder), MutableStateFlow(mapOf("one" to CarRecord("one"))))
            val own = Shelf(book, "one")
            assertTrue(own.change { it.copy(hidden = listOf(run)) })
            val hidden = Shelf(book, "one", run.id)
            val value = FoundValue(coolant, listOf(Meaning("a", "Coolant")))
            assertTrue(hidden.change(accepted = true) { it.copy(values = listOf(value), exports = listOf(ExportMark("7f3a", 1, emptyMap()))) })
            assertTrue(assertNotNull(own.open()).values.isEmpty())
            assertEquals(listOf(value), hidden.open()?.values)
            assertEquals(1, hidden.run(book.all.value)?.rounds)
            assertEquals(hidden, book.belongs("one", "{\"export\": \"7f3a\"}"))
            assertEquals(own, book.belongs("one", "{\"export\": \"0000\"}"))
        } finally {
            folder.deleteRecursively()
        }
    }
}

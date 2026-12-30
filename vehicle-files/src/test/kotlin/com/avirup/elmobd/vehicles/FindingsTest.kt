package com.avirup.elmobd.vehicles

import java.io.File
import java.nio.file.Files
import kotlin.test.*

class FindingsTest {
    private val folder = Files.createTempDirectory("findings").toFile()
    private val store = FindingsStore(folder)
    @AfterTest fun clean() { folder.deleteRecursively() }

    private val place = ValuePlace("7E8", "2104", 48, 8)
    private val full = Findings("one", listOf(FoundValue(place, listOf(Meaning("blower", "Blower speed", 60, "Four steps", factor = 1.0, unit = "step",
        states = mapOf("0" to "Off"), results = listOf(CheckResult("7f3a-1", "s1", 5, "0123", CheckKind.OnePerOption, Outcome.Passed, 3, 3, listOf(place.copy(bit = 0)))))))),
        listOf(GuidedTest("7f3a-1", Condition.Idle, 3, listOf(TestStep(StepKind.Select, "blower", listOf("0", "1"))), listOf(Expectation("blower", 0, CheckKind.OnePerOption)))),
        listOf(ExportMark("7f3a", 4, mapOf("7E8/2104" to 8))), listOf(assertNotNull(PlaygroundActions.own("Seat heating", listOf("off", "low", "high")))))

    @Test fun findingsComeBackAsTheyWere() {
        assertEquals(Findings("one"), store.load("one"))
        store.save(full)
        assertEquals(full, FindingsStore(folder).load("one"))
        assertEquals("blower", full.meaning("blower")?.second?.id)
    }

    @Test fun aDamagedFileIsKeptAsideAndANewerOneIsLeftAlone() {
        File(folder, "findings-one.json").writeText("""{"format":1,"findings":{""")
        assertFailsWith<FindingsError> { store.load("one") }
        assertTrue(File(folder, "findings-one.json.damaged").isFile)
        assertEquals(Findings("one"), store.load("one"))
        val newer = File(folder, "findings-two.json").apply { writeText("""{"format":2,"other":1}""") }
        assertFailsWith<FindingsError> { store.load("two") }
        assertTrue(newer.isFile)
        // Another car's findings under this name.
        store.save(full)
        File(folder, "findings-one.json").renameTo(File(folder, "findings-three.json"))
        assertFailsWith<FindingsError> { store.load("three") }
    }

    @Test fun promotionsAndHiddenRunsAreSaved() {
        val promoted = full.change("blower") { it.copy(promoted = true) }.copy(judged = listOf("s1"),
            hidden = listOf(HiddenRun("a1", 5, "An LLM", mapOf("7E8/2131" to "7E8/2104"), full, rounds = 1, driverMs = 9)))
        store.save(promoted)
        assertEquals(promoted, FindingsStore(folder).load("one"))
        assertEquals(full.values, promoted.change("blower") { it.copy(promoted = false) }.values)
    }

    @Test fun aPromotedFindingIsKnownUntilALaterTestContradictsIt() {
        fun result(at: Long, outcome: Outcome, check: CheckKind = CheckKind.OnePerOption) = CheckResult("t", "s$at", at, "$at", check, outcome, 3, 3)
        fun Findings.and(vararg results: CheckResult) = change("blower") { it.copy(results = it.results + results) }
        assertTrue(full.known.isEmpty())
        val promoted = full.change("blower") { it.copy(promoted = true) }
        assertEquals(place to "blower", promoted.known.single().let { (where, meaning) -> where to meaning.id })
        val against = promoted.and(result(6, Outcome.Failed))
        assertTrue(against.known.isEmpty())
        // The driver's choice stays, so a test that passes again brings it back. Staying the same does not.
        assertTrue(against.and(result(7, Outcome.Passed, CheckKind.Same)).known.isEmpty())
        assertEquals(1, against.and(result(7, Outcome.Passed)).known.size)
        assertEquals(1, promoted.and(result(6, Outcome.Unclear)).known.size)
    }

    @Test fun aSearchRemembersEveryNumberInLittleSpace() {
        val every = BlockSearch("7E8", 0x22, listOf(FoundBlock("22F40C", 2)), IdSet.of(listOf(0x1A40)), IdSet.of(0..0xFFFF), SearchEnd.Complete, 0x1A41, again = true)
        val searched = full.searched(every).searched(BlockSearch("7E8", 0x21))
        store.save(searched)
        assertEquals(searched, FindingsStore(folder).load("one"))
        val file = File(folder, "findings-one.json")
        assertTrue(file.length() < 30_000, "${file.length()}")
        assertEquals(0x10000, every.tried.size)
        assertTrue(0x1A40 in every.locked && 0x1A41 !in every.locked)
        // A newer result replaces the older one of the same service.
        assertEquals(1, searched.searched(BlockSearch("7E8", 0x22)).searches.count { it.service == 0x22 })
        file.writeText(file.readText().replace("\"at\":6721", "\"locked\":\"?\",\"at\":6721"))
        assertFailsWith<FindingsError> { store.load("one") }
    }

    @Test fun forgettingTheCarDeletesItsFindings() {
        val cars = CarStore(folder)
        cars.save(CarRecord("one"))
        store.save(full)
        cars.delete("one")
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    @Test fun everyActionIsUsable() {
        val all = PlaygroundActions.all
        assertEquals(all.size, all.map { it.id }.distinct().size)
        for (item in all) {
            assertTrue(TestRules.isName(item.name) && item.steps.isNotEmpty() && item.conditions.isNotEmpty(), item.id)
            assertTrue(item.steps.all { it in setOf(StepKind.Switch, StepKind.Select, StepKind.Change, StepKind.Enter) }, item.id)
            // Nothing is ever asked while driving.
            assertTrue(item.conditions.none { it == Condition.Moving || it == Condition.Revving }, item.id)
            assertEquals(StepKind.Select in item.steps, item.options.isNotEmpty(), item.id)
            assertTrue(item.options.size <= TestRules.OPTIONS, item.id)
            assertEquals(StepKind.Enter in item.steps, item.unit != null && item.min != null && item.max != null, item.id)
            assertEquals(StepKind.Change in item.steps, item.change != null, item.id)
        }
        assertEquals(listOf(Condition.EngineOff), all.first { it.id == "gearLever" }.conditions)
        assertTrue(all.none { item -> listOf("airbag", "belt", "fuse", "handbrake").any { it in item.id.lowercase() } })
    }

    private val items = PlaygroundActions.all
    private fun problem(condition: Condition, step: TestStep, red: Double? = null, check: CheckKind = CheckKind.Same, repeat: Int = 3) =
        TestRules.problem(GuidedTest("t", condition, repeat, listOf(step), listOf(Expectation("x", 0, check, "engine.rpm"))), items, red)

    @Test fun onlyTheListedActionsAreAllowed() {
        assertNull(problem(Condition.Idle, TestStep(StepKind.Switch, "highBeam"), check = CheckKind.FollowsSwitch))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Switch, "airbag")))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Select, "highBeam", listOf("a", "b"))))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Select, "blower", listOf("0", "9"))))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Select, "gearLever", listOf("1", "2"))))
        assertNull(problem(Condition.EngineOff, TestStep(StepKind.Change, "tyrePressure", direction = Direction.Down, amount = 3.0, label = "Front left")))
        assertNotNull(problem(Condition.EngineOff, TestStep(StepKind.Change, "tyrePressure", direction = Direction.Down, amount = 30.0)))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Switch, "highBeam"), check = CheckKind.OnePerOption))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Switch, "highBeam"), repeat = 99))
    }

    @Test fun holdingAndDrivingStaySafe() {
        fun hold(max: Double) = TestStep(StepKind.Hold, reading = "engine.rpm", min = 2_000.0, max = max, seconds = 5)
        assertNull(problem(Condition.Revving, hold(3_000.0)))
        assertNotNull(problem(Condition.Revving, hold(3_500.0)))
        assertNull(problem(Condition.Revving, hold(3_500.0), red = 5_500.0))
        assertNotNull(problem(Condition.Revving, hold(5_500.0), red = 5_500.0))
        assertNotNull(problem(Condition.Moving, hold(2_500.0)))
        assertNull(problem(Condition.Moving, TestStep(StepKind.Drive, speeds = listOf(20, 60), seconds = 300)))
        assertNotNull(problem(Condition.Moving, TestStep(StepKind.Drive, speeds = listOf(120))))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Drive, speeds = listOf(20))))
        assertNotNull(problem(Condition.Moving, TestStep(StepKind.Switch, "highBeam")))
        assertNotNull(problem(Condition.Idle, TestStep(StepKind.Wait, reading = "engine.unknown", min = 5.0)))
    }

    @Test fun anOwnItemNeedsAShortNameAndNoneOrSeveralOptions() {
        assertEquals(listOf(StepKind.Switch), PlaygroundActions.own(" Radio ", emptyList())?.steps)
        assertEquals("ownSeatHeating", PlaygroundActions.own("Seat heating", listOf("off", "low"))?.id)
        assertNull(PlaygroundActions.own("", emptyList()))
        assertNull(PlaygroundActions.own("Radio", listOf("on")))
        assertNull(PlaygroundActions.own("Radio", listOf("on", "on")))
        assertNull(PlaygroundActions.own("x".repeat(41), emptyList()))
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.*
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class LlmPackageTest {
    // Invented.
    private val vin = "TESTCAR0000000001"
    private val serial = "SER1ALX42"

    // Engine speed, a switch, a constant and noise. The second block holds the private IDs.
    private fun recording(wide: Int = 4, secret: String = ""): List<RecordedReply> {
        val random = Random(2)
        return (0 until 240).flatMap { i ->
            val rpm = (4 * (1_800 + 900 * sin(i / 9.0))).toInt()
            val word = listOf(rpm / 256, rpm % 256)
            listOf(RecordedReply(1, i * 500L, i * 500L + 90, "7E8", "2101", TripOutcome.Value, word + listOf(i / 40 % 2, 0x5A) + List(wide) { random.nextInt(256) }),
                RecordedReply(1, i * 500L + 120, i * 500L + 200, "7E8", "2102", TripOutcome.Value, secret.map { it.code } + listOf(i % 250)),
                RecordedReply(1, i * 500L + 250, i * 500L + 330, "7E8", "010C", TripOutcome.Value, word))
        }
    }

    private suspend fun export(replies: List<RecordedReply>, findings: Findings = Findings("one"), file: VehicleFile? = null, ids: List<String> = listOf(vin, serial)) =
        llmPackage("7f3a", 5, LlmContents(listOf(replies), profiles(CandidateValues.of(listOf(replies))), findings, file = file, privateIds = ids))

    @Test fun theExportHoldsProfilesStepsAndASampleThatCanBeRead() = runTest {
        val made = export(recording())
        val text = assertNotNull(made.text)
        assertTrue("7E8 2101 bit=0 width=16" in text)
        assertTrue("follows engine.rpm = raw*0.25" in text)
        assertTrue("7E8 2101: 8 bytes" in text)
        assertTrue(PlaygroundActions.all.all { "${it.id}: " in text })
        assertEquals(mapOf("7E8/2101" to 8, "7E8/2102" to 1), made.mark.blocks)
        assertEquals(0, made.left)

        val reply = ReplyReader(Findings("one").exported(made.mark)).read(sampleReply("7f3a", "7E8", "2101"))
        assertTrue(reply.refused.isEmpty(), "${reply.refused}")
        assertEquals(1, reply.values.size)
        assertEquals(1, reply.tests.size)
        // The export itself is no reply.
        assertFailsWith<ReplyError> { ReplyReader(Findings("one").exported(made.mark)).read(text) }
    }

    @Test fun aPrivateIdNeverGetsOut() = runTest {
        for (secret in listOf(vin, serial, vin.take(6), "xx" + serial.lowercase())) {
            val text = assertNotNull(export(recording(secret = secret)).text, secret)
            val hex = secret.takeLast(6).map { "%02X".format(it.code) }.joinToString(" ")
            assertFalse(hex in text, secret)
            assertTrue("XX XX" in text)
        }
        // An ID in a text that came from outside blocks the export.
        val leaking = Findings("one", listOf(FoundValue(ValuePlace("7E8", "2101", 16, 8), listOf(Meaning("a", "Serial $serial")))))
        assertNull(export(recording(), leaking).text)
        assertNotNull(export(recording(), leaking, ids = emptyList()).text)
    }

    @Test fun aLargeExportDropsTheLeastUsefulValuesAndSaysSo() = runTest {
        val replies = recording().filter { it.wire != "2102" } + (0 until 14).flatMap { block ->
            val random = Random(block)
            (0 until 60).map { i -> RecordedReply(1, i * 500L + 10, i * 500L + 90, "7E8", "21%02X".format(0x20 + block), TripOutcome.Value, List(38) { random.nextInt(256) }) }
        }
        val named = ValuePlace("7E8", "2120", 0, 8)
        val made = export(replies.sortedBy { it.sentMs }, Findings("one", listOf(FoundValue(named, listOf(Meaning("a", "Something"))))))
        val text = assertNotNull(made.text)
        assertTrue(made.left > 0)
        assertTrue("${made.left} less useful values are left out" in text)
        assertTrue(text.length <= 60_000, "${text.length}")
        assertTrue("follows engine.rpm" in text)
        assertTrue("7E8 2120 bit=0 width=8 | Irregular" in text)
    }

    @Test fun earlierResultsAndUncheckedValuesOfTheFileGoIn() = runTest {
        val result = CheckResult("7f3a-1", "s", 1, "01", CheckKind.FollowsSwitch, Outcome.Failed, 0, 5)
        val findings = Findings("one", listOf(FoundValue(ValuePlace("7E8", "2101", 23, 1), listOf(Meaning("beam", "High beam", 40, results = listOf(result))))))
        assertTrue("beam | High beam | your probability 40 | score ruled out | FollowsSwitch failed, 0 of 5 rounds" in assertNotNull(export(recording(), findings).text))

        val file = BundledFiles.all.first { it.ecus.any { ecu -> ecu.reads.isNotEmpty() } }
        val open = file.ecus.sumOf { ecu -> ecu.reads.sumOf { read -> read.layout.fields.count { it.id !in read.confirmed } } }
        val with = findings.with(file)
        assertEquals(open + 1, with.values.sumOf { it.meanings.size })
        assertTrue(with.values.flatMap { it.meanings }.filter { it.id != "beam" }.all { it.origin == Origin.File })
        assertEquals(with, with.with(file))
        assertFalse(file.name in assertNotNull(export(recording(), with, file).text))
    }

    // A promotion that a later test contradicts must go back to the LLM, not stay settled.
    @Test fun aContradictedFindingIsInvestigatedAgain() = runTest {
        fun result(at: Long, outcome: Outcome) = CheckResult("7f3a-1", "s$at", at, "$at", CheckKind.FollowsSwitch, outcome, 5, 5)
        val beam = Meaning("beam", "High beam", 40, promoted = true, results = listOf(result(1, Outcome.Passed), result(2, Outcome.Passed)))
        // The switch in the recording.
        val place = ValuePlace("7E8", "2101", 23, 1)
        suspend fun text(meaning: Meaning) = assertNotNull(export(recording(), Findings("one", listOf(FoundValue(place, listOf(meaning))))).text)
        val settled = "# Already known, no work needed\n7E8 2101 bit=23 width=1 | High beam"
        val listed = "7E8 2101 bit=23 width=1 | OnOff"

        val known = text(beam)
        assertTrue(settled in known)
        assertFalse(listed in known)
        assertFalse("beam | High beam" in known)

        val against = text(beam.copy(results = beam.results + result(3, Outcome.Failed)))
        assertFalse("# Already known" in against)
        assertTrue(listed in against)
        assertTrue("beam | High beam | your probability 40 | score 40" in against)
        assertTrue("FollowsSwitch failed" in against)
    }

    @Test fun numbersAreTheSameOnEveryPhone() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("0.392157", plainNumber(100.0 / 255))
            assertEquals("-48", plainNumber(-48.0))
            assertEquals("12000", plainNumber(12000.0))
            assertEquals("0", plainNumber(-0.0))
        } finally { java.util.Locale.setDefault(before) }
    }
}

package com.avirup.elmobd.vehicles

import kotlin.test.*

class ReplyReaderTest {
    private val findings = Findings("one", exports = listOf(ExportMark("7f3a", 4, mapOf("7E8/2104" to 8, "7E8/2101" to 38))))
    private val reader = ReplyReader(findings)

    private fun value(id: String = "blower", request: String = "2104", bit: Int = 48, more: String = "") =
        """{"ecu":"7E8","request":"$request","bit":$bit,"width":8,"meanings":[{"id":"$id","name":"Blower speed","probability":60,"why":"Four steps"$more}]}"""
    private val test = """{"condition":"idle","repeat":3,"steps":[{"step":"select","item":"blower","options":["0","1","2","3"]}],
        "expect":[{"meaning":"blower","during":0,"check":"onePerOption"}]}"""
    private fun reply(values: String = value(), tests: String = test, export: String = "7f3a", format: Int = 1) =
        """{"format":$format,"export":"$export","values":[$values],"tests":[$tests]}"""

    @Test fun theReplyIsFoundInsideOtherText() {
        val found = reader.read("Here is what I think {see below}:\n```json\n${reply()}\n```\nTell me how it goes!")
        assertEquals("7f3a", found.export)
        assertEquals(ValuePlace("7E8", "2104", 48, 8), found.values.single().place)
        assertEquals(60, found.values.single().meanings.single().probability)
        assertEquals("7f3a-1", found.tests.single().id)
        assertEquals(Condition.Idle, found.tests.single().condition)
        assertTrue(found.refused.isEmpty(), "${found.refused}")
    }

    @Test fun anUnusableReplyIsRefusedAsAWhole() {
        val vin = "TESTCAR0000000001"
        val all = listOf("", "I do not know.", reply().dropLast(5), reply(export = "zzzz"), reply(format = 2),
            reply().replace("\"export\"", "\"format\":1,\"export\""), reply(value(more = ",\"unit\":\"$vin\"")),
            """{"format":1,"export":"7f3a","values":5}""", "{\"format\":1,\"export\":\"7f3a\",\"x\":\"" + "a".repeat(ReplyReader.MAX_BYTES) + "\"}")
        for (text in all) {
            val failure = assertFailsWith<ReplyError>(text.take(80)) { reader.read(text) }
            assertFalse(vin in failure.message.orEmpty())
        }
    }

    @Test fun aWrongItemCostsOnlyItself() {
        fun refused(values: String = value(), tests: String = test) = reader.read(reply(values, tests)).refused
        val good = value()
        val found = reader.read(reply("$good,${value("a", request = "2105")},${value("b", bit = 60)},${value("c", request = "3E00")},${value("d", request = "2180")}"))
        assertEquals(1, found.values.size)
        assertEquals(4, found.refused.size, "${found.refused}")
        assertEquals(1, refused("$good,$good").size)
        assertEquals(1, refused("$good,${value("blower", bit = 0)}").size)
        assertEquals(1, refused("$good,${value("x", bit = 0).replace("60", "160")}").size)
        assertEquals(1, refused("$good,{\"ecu\":\"7E8\"}").size)
        assertEquals(1, refused("$good,${value("x", bit = 0, more = ",\"factor\":0,\"unit\":\"V\"")}").size)

        for (wrong in listOf(test.replace("select", "actuate"), test.replace("\"item\":\"blower\"", "\"item\":\"airbag\""), test.replace("idle", "racing"),
            test.replace("\"meaning\":\"blower\"", "\"meaning\":\"ghost\""), test.replace("\"during\":0", "\"during\":7"), test.replace("onePerOption", "write"))) {
            val mixed = reader.read(reply(tests = "$wrong,$test"))
            assertEquals(1, mixed.tests.size, wrong)
            assertEquals(1, mixed.refused.size, wrong)
        }
    }

    @Test fun aLongReplyIsCutAtItsLimits() {
        val many = (0 until 70).joinToString(",") { value("m$it", request = if (it < 38) "2101" else "2104", bit = if (it < 38) it * 8 else (it - 38) % 8 * 8) }
        val found = reader.read(reply(many, List(25) { test }.joinToString(",").replace("\"blower\",\"during\"", "\"m0\",\"during\"")))
        assertTrue(found.values.size <= ReplyReader.VALUES)
        assertEquals(ReplyReader.TESTS, found.tests.size)
        assertEquals(1, found.refused.count { "values are used" in it })
    }

    @Test fun aSecondReplyKeepsTheResultsOfTheFirst() {
        val result = CheckResult("7f3a-1", "s", 1, "01", CheckKind.OnePerOption, Outcome.Passed, 3, 3)
        val first = findings.with(reader.read(reply())).change("blower") { it.copy(results = listOf(result)) }
        val second = first.with(ReplyReader(first).read(reply(value().replace("60", "80"))))
        assertEquals(80, second.meaning("blower")?.second?.probability)
        assertEquals(listOf(result), second.meaning("blower")?.second?.results)
        assertEquals(1, second.tests.size)
        // Another formula was not measured yet.
        val changed = second.with(ReplyReader(second).read(reply(value(more = ",\"factor\":2,\"unit\":\"step\""))))
        assertTrue(assertNotNull(changed.meaning("blower")).second.results.isEmpty())
        // The same ID cannot move to another value.
        assertEquals(1, ReplyReader(first).read(reply(value(bit = 0), tests = "")).refused.size)
    }

    @Test fun aReplyCorrectsAContradictedFindingButNotAKnownOne() {
        fun result(at: Long, outcome: Outcome) = CheckResult("7f3a-1", "s$at", at, "$at", CheckKind.OnePerOption, outcome, 3, 3)
        val known = findings.with(reader.read(reply())).change("blower") { it.copy(promoted = true, results = listOf(result(1, Outcome.Passed))) }
        fun Findings.after(values: String) = assertNotNull(with(ReplyReader(this).read(reply(values))).meaning("blower")).second
        val formula = value(more = ",\"factor\":2,\"unit\":\"step\"")
        assertEquals(known.meaning("blower")?.second, known.after(formula))

        val against = known.change("blower") { it.copy(results = it.results + result(2, Outcome.Failed)) }
        val corrected = against.after(formula)
        assertEquals(2.0, corrected.factor)
        assertFalse(corrected.promoted)
        assertTrue(corrected.results.isEmpty())
        // The driver promoted this meaning and no other.
        val same = against.after(value().replace("60", "80"))
        assertEquals(80, same.probability)
        assertTrue(same.promoted)
        assertEquals(2, same.results.size)
        val renamed = against.after(value().replace("Blower speed", "Wiper speed"))
        assertEquals("Wiper speed", renamed.name)
        assertFalse(renamed.promoted)
    }
}

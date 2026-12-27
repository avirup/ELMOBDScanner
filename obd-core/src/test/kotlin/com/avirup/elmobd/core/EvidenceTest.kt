package com.avirup.elmobd.core

import kotlin.test.*

class EvidenceTest {
    private val ecu = "7E8"
    private val adapter = Firmware("ELM327 v1.5", "1.5")
    private val fromFile: Evidence<String> = Evidence.Known("file", Origin(ecu, Source.VehicleFile))
    private fun said(value: String, at: Long = 1, from: String = ecu): Evidence<String> =
        Evidence.of(EcuAnswer.Data(from, value), at, adapter)
    private fun refused(code: Int): Evidence<String> = Evidence.of(EcuAnswer.Refused(ecu, code), 5)
    private fun valueOf(evidence: Evidence<String>) = assertIs<Evidence.Known<String>>(evidence).value

    private val failures: List<Evidence<String>> = listOf(
        Evidence.of(null, 5), Evidence.of(EcuAnswer.Waiting(ecu), 5), Evidence.of(EcuAnswer.Damaged(ecu), 5),
        Evidence.of(EcuAnswer.Mismatch(ecu), 5), refused(0x22))

    @Test fun keepsEveryStateApart() {
        assertNull(assertIs<Evidence.NotAnswered>(Evidence.of<String>(null, 1)).refusal)
        assertIs<Evidence.NotAnswered>(Evidence.of<String>(EcuAnswer.Waiting(ecu), 1))
        assertIs<Evidence.Invalid>(Evidence.of<String>(EcuAnswer.Damaged(ecu), 1))
        assertIs<Evidence.Invalid>(Evidence.of<String>(EcuAnswer.Mismatch(ecu), 1))
        assertEquals(0x22, assertIs<Evidence.NotAnswered>(refused(0x22)).refusal)
        for (code in listOf(0x11, 0x12, 0x31)) assertEquals(code, assertIs<Evidence.Unsupported>(refused(code)).refusal)
        assertEquals("a", valueOf(said("a")))
    }

    @Test fun recordsWhereAValueCameFrom() =
        assertEquals(Origin(ecu, Source.Connection, 7, adapter), said("a", at = 7).origin)

    @Test fun theLatestValidReplyWins() {
        assertEquals("new", valueOf(said("new").over(said("old"))))
        assertEquals("new", valueOf(said("new").over(fromFile)))
        assertEquals("new", valueOf(said("new").over(refused(0x12))))
        // The phone's clock was set back in between.
        assertEquals("new", valueOf(said("new", at = 10).over(said("old", at = 99))))
    }

    @Test fun aFailedRequestNeverErasesAnything() {
        val list = Evidence.NotAsked.withSupport(false, Origin(ecu, Source.Connection, 1))
        for (failure in failures) for (known in listOf(said("a"), fromFile, refused(0x11), list)) {
            assertSame(known, failure.over(known))
        }
    }

    @Test fun showsTheLatestFailureWhileNothingIsKnown() {
        for (new in failures) for (old in failures + Evidence.NotAsked) assertSame(new, new.over(old))
        for (old in failures) assertSame(old, Evidence.NotAsked.over(old))
    }

    @Test fun aRefusalReplacesTheFileButNotTheCar() {
        val saved = said("a").reopened()
        assertSame(saved, refused(0x12).over(saved))
        assertIs<Evidence.Unsupported>(refused(0x12).over(fromFile))
    }

    @Test fun followsTheListOfTheEcu() {
        val origin = Origin(ecu, Source.Connection, 9)
        // Only PID 0C is listed.
        val page = SupportBitmap(0, listOf(0x00, 0x10, 0x00, 0x00))
        val missing = said("a").withSupport(page.supports(0x0D), origin)
        assertEquals(origin, assertIs<Evidence.Unsupported>(missing).origin)
        assertNull(missing.refusal)
        assertSame(Evidence.NotAsked, missing.withSupport(page.supports(0x0C), origin))
        val known = said("a")
        assertSame(known, known.withSupport(page.supports(0x0C), origin))
        // Another page says nothing about this one.
        assertSame(known, known.withSupport(page.supports(0x2F), origin))
    }

    @Test fun aNewConnectionKeepsWhatTheCarSaid() {
        val saved = said("car", at = 3).reopened(fromFile)
        assertEquals("car", valueOf(saved))
        assertEquals(Origin(ecu, Source.LocalCopy, 3, adapter), saved.origin)
        val unsupported = assertIs<Evidence.Unsupported>(refused(0x11).reopened(fromFile))
        assertEquals(Source.LocalCopy, unsupported.origin.source)
        assertEquals(0x11, unsupported.refusal)
    }

    @Test fun aNewConnectionTakesTheRestFromTheFile() {
        for (old in failures + Evidence.NotAsked) {
            assertSame(fromFile, old.reopened(fromFile))
            assertSame(Evidence.NotAsked, old.reopened())
        }
        val newer: Evidence<String> = Evidence.Known("newer file", Origin(ecu, Source.VehicleFile))
        assertSame(newer, fromFile.reopened(newer))
        // The new version of the file no longer has it.
        assertSame(Evidence.NotAsked, fromFile.reopened())
        assertFailsWith<IllegalArgumentException> { fromFile.reopened(said("a")) }
    }

    @Test fun neverMixesEcus() {
        val other = said("b", from = "7E9")
        assertFailsWith<IllegalArgumentException> { other.over(said("a")) }
        assertFailsWith<IllegalArgumentException> { other.over(fromFile) }
        assertFailsWith<IllegalArgumentException> { other.reopened(fromFile) }
        assertFailsWith<IllegalArgumentException> { other.withSupport(false, Origin(ecu, Source.Connection, 1)) }
    }

    @Test fun refusesAnImpossibleOrigin() {
        assertFailsWith<IllegalArgumentException> { Origin(ecu, Source.Connection) }
        assertFailsWith<IllegalArgumentException> { Origin(ecu, Source.VehicleFile, 1) }
        assertFailsWith<IllegalArgumentException> { Origin(ecu, Source.VehicleFile, adapter = adapter) }
        assertFailsWith<IllegalArgumentException> { Origin(" ", Source.VehicleFile) }
    }

    @Test fun printingNeverShowsTheValue() {
        assertFalse("private" in said("private").toString())
        assertFalse("private" in said("private").reopened().toString())
    }

    // From the adapter's text to evidence. The second reply is cut short.
    @Test fun worksFromTheRawReply() {
        fun page(line: String) = Evidence.of(
            ObdDecoder.readings(Protocol.Can11Fast.decode(listOf(line)), mapOf(0 to 4)).singleOrNull(), 1)
        val first = page("7E8 06 41 00 BE 3F A8 13")
        val lost = page("7E8 06 41 00 BE 3F")
        assertIs<Evidence.Invalid>(lost)
        assertEquals(listOf(0xBE, 0x3F, 0xA8, 0x13), assertIs<Evidence.Known<Map<Int, List<Int>>>>(lost.over(first)).value[0])
    }
}

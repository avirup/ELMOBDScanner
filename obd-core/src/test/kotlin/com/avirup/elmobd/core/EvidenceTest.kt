package com.avirup.elmobd.core

import kotlin.test.*

class EvidenceTest {
    private val ecu = "7E8"
    private val adapter = Firmware("ELM327 v1.5", "1.5")
    private val car = VehicleScope()
    private val calibration = RequestItem(9, 4)
    private val fact = Fact.Discovery(car, ecu, "calibration")
    private val connected = Origin(fact, Source.Connection, 5, adapter)
    private val support = connected.copy(fact = Fact.Support(car, ecu, 0x0C))
    private val yes = SupportBitmap(0, listOf(0, 0x10, 0, 0))
    private val no = SupportBitmap(0, listOf(0, 0, 0, 0))
    private val fromFile: Evidence<String> = Evidence.Known("file", Origin(fact, Source.VehicleFile))
    private fun said(value: String, at: Long = 1, from: String = ecu): Evidence<String> =
        Evidence.of(EcuAnswer.Data(from, value, calibration), connected.copy(fact = fact.copy(ecu = from), at = at), calibration)
    private fun refused(code: Int): Evidence<String> = Evidence.of(EcuAnswer.Refused(ecu, code, 9, 4), connected, calibration)
    private fun valueOf(evidence: Evidence<String>) = assertIs<Evidence.Known<String>>(evidence).value

    private val failures: List<Evidence<String>> = listOf(
        Evidence.of(null, connected), Evidence.of(EcuAnswer.Waiting(ecu), connected), Evidence.of(EcuAnswer.Damaged(ecu), connected),
        Evidence.of(EcuAnswer.Mismatch(ecu), connected), refused(0x22))

    @Test fun keepsEveryStateApart() {
        assertNull(assertIs<Evidence.NotAnswered>(Evidence.of<String>(null, connected)).refusal)
        assertIs<Evidence.NotAnswered>(Evidence.of<String>(EcuAnswer.Waiting(ecu), connected))
        assertIs<Evidence.Invalid>(Evidence.of<String>(EcuAnswer.Damaged(ecu), connected))
        assertIs<Evidence.Invalid>(Evidence.of<String>(EcuAnswer.Mismatch(ecu), connected))
        assertEquals(0x22, assertIs<Evidence.NotAnswered>(refused(0x22)).refusal)
        for (code in listOf(0x11, 0x12, 0x31)) assertEquals(code, assertIs<Evidence.Unsupported>(refused(code)).refusal)
        assertEquals("a", valueOf(said("a")))
    }

    @Test fun recordsWhereAValueCameFrom() =
        assertEquals(Origin(fact, Source.Connection, 7, adapter), said("a", at = 7).origin)

    @Test fun theLatestValidReplyWins() {
        assertEquals("new", valueOf(said("new").over(said("old"))))
        assertEquals("new", valueOf(said("new").over(fromFile)))
        assertEquals("new", valueOf(said("new").over(refused(0x12))))
        // The phone's clock was set back in between.
        assertEquals("new", valueOf(said("new", at = 10).over(said("old", at = 99))))
    }

    @Test fun aFailedRequestNeverErasesAnything() {
        val list = Evidence.Unsupported(connected)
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
        val missing = Evidence.support(no, support)
        assertEquals(support, assertIs<Evidence.Unsupported>(missing).origin)
        assertNull(missing.refusal)
        val known = Evidence.support(yes, support).over(missing)
        assertTrue(assertIs<Evidence.Known<Boolean>>(known).value)
        assertIs<Evidence.Unsupported>(missing.over(known))
        val otherPage = SupportBitmap(0x20, listOf(0, 0, 0, 0))
        assertSame(known, Evidence.support(otherPage, support).over(known))
    }

    @Test fun aFileCannotUndoSupportEvenBeforeTheFirstReading() {
        val file = Origin(support.fact, Source.VehicleFile)
        val absent = Evidence.support(no, file)
        val known = Evidence.support(yes, support).over(absent)
        assertFailsWith<IllegalArgumentException> { Evidence.Known(0, support) }
        assertSame(known, absent.over(known))
        val saved = known.reopened(absent).reopened(absent)
        assertTrue(assertIs<Evidence.Known<Boolean>>(saved).value)
        assertEquals(support.copy(source = Source.LocalCopy), saved.origin)
        val unsupported = Evidence.support(no, support)
        assertSame(unsupported, Evidence.support(yes, file).over(unsupported))
    }

    @Test fun protectsTheCurrentConnectionFromStaleSources() {
        val current = said("current")
        val saved = said("saved").reopened()
        assertSame(current, fromFile.over(current))
        assertSame(saved, fromFile.over(saved))
        assertSame(current, saved.over(current))
        assertSame(current, current.over(saved))
        assertSame(saved, saved.over(fromFile))
    }

    @Test fun neverMixesCarsPidsOrFacts() {
        val otherCar = connected.copy(fact = Fact.Discovery(VehicleScope(), ecu, "calibration"))
        val otherFact = connected.copy(fact = Fact.Discovery(car, ecu, "version"))
        for (origin in listOf(otherCar, otherFact)) {
            val other = Evidence.Known("other", origin)
            assertFailsWith<IllegalArgumentException> { other.over(said("a")) }
            assertFailsWith<IllegalArgumentException> { other.reopened(fromFile) }
        }
        val otherPid = support.copy(fact = Fact.Support(car, ecu, 0x0D))
        assertFailsWith<IllegalArgumentException> { Evidence.support(no, otherPid).over(Evidence.support(yes, support)) }
        assertFailsWith<IllegalArgumentException> { Evidence.support(yes, connected) }
    }

    @Test fun groupedOrUnrelatedRefusalsAreInconclusive() {
        val reply = Protocol.Can11Fast.decode(listOf("7E8 03 7F 01 31"))
        fun refusal(vararg widths: Pair<Int, Int>) =
            Evidence.of(ObdDecoder.readings(reply, mapOf(*widths)).single(), support)
        assertEquals(0x31, assertIs<Evidence.NotAnswered>(refusal(12 to 2, 13 to 1)).refusal)
        assertIs<Evidence.NotAnswered>(refusal(13 to 1))
        assertIs<Evidence.Unsupported>(refusal(12 to 2))
        assertIs<Evidence.NotAnswered>(Evidence.of(EcuAnswer.Refused(ecu, 0x12, 9, 12), support))
    }

    @Test fun discoveriesRequireTheMatchingRequestAndImmutableValues() {
        for (other in listOf(RequestItem(1, 4), RequestItem(9, 5))) {
            val refusal = EcuAnswer.Refused(ecu, 0x31, other.service, other.item)
            assertIs<Evidence.NotAnswered>(Evidence.of(refusal, connected, calibration))
            assertIs<Evidence.Invalid>(Evidence.of(EcuAnswer.Data(ecu, "other", other), connected, calibration))
        }
        assertIs<Evidence.NotAnswered>(Evidence.of(EcuAnswer.Refused(ecu, 0x31, 9, 4), connected))
        assertIs<Evidence.Invalid>(Evidence.of(EcuAnswer.Data(ecu, "group", null), connected))
        assertFailsWith<IllegalArgumentException> { Evidence.discovery(mutableListOf(1), connected) }
        assertFailsWith<IllegalArgumentException> { Evidence.discovery(mutableMapOf(1 to 2), connected) }
    }

    @Test fun zeroIsLiveOnly() {
        val live = connected.copy(fact = Fact.Live(car, ecu, "engine.rpm"))
        val sample = MeasuredValue.Number(0.0)
        val zero = Evidence.live(mapOf("engine.rpm" to sample), live)
        assertSame(sample, assertIs<Evidence.Known<MeasuredValue>>(zero).value)
        assertIs<Evidence.NotAnswered>(Evidence.live(mapOf("other" to sample), live))
        for (raw in listOf(0, sample)) assertIs<Evidence.Invalid>(Evidence.of(EcuAnswer.Data(ecu, raw, null), live))
        assertSame(Evidence.NotAsked, zero.reopened())
        assertIs<Evidence.NotAnswered>(Evidence.of(EcuAnswer.Refused(ecu, 0x31, 1, 12), live))
        assertFailsWith<IllegalArgumentException> { Origin(live.fact, Source.VehicleFile) }
        assertFailsWith<IllegalArgumentException> { live.copy(source = Source.LocalCopy) }
    }

    @Test fun vehicleWideFactsKeepTheirOriginalAdapter() {
        val origin = connected.copy(fact = Fact.Discovery(car, null, "protocol"), adapterScope = AdapterScope("A"))
        val saved = Evidence.Known(Protocol.Can11Fast, origin).reopened().reopened()
        assertNull(saved.origin?.fact?.ecu)
        assertSame(origin.adapterScope, saved.origin?.adapterScope)
        assertEquals(origin.copy(source = Source.LocalCopy), saved.origin)
        assertNotEquals(origin, origin.copy(adapterScope = AdapterScope("B")))
    }

    @Test fun aNewConnectionKeepsWhatTheCarSaid() {
        val saved = said("car", at = 3).reopened(fromFile)
        assertEquals("car", valueOf(saved))
        assertEquals(Origin(fact, Source.LocalCopy, 3, adapter), saved.origin)
        val unsupported = assertIs<Evidence.Unsupported>(refused(0x11).reopened(fromFile))
        assertEquals(Source.LocalCopy, unsupported.origin.source)
        assertEquals(0x11, unsupported.refusal)
    }

    @Test fun aNewConnectionTakesTheRestFromTheFile() {
        for (old in failures + Evidence.NotAsked) {
            assertSame(fromFile, old.reopened(fromFile))
            assertSame(Evidence.NotAsked, old.reopened())
        }
        val newer: Evidence<String> = Evidence.Known("newer file", Origin(fact, Source.VehicleFile))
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
        assertFailsWith<IllegalArgumentException> { Evidence.of(EcuAnswer.Data("7E9", "b", calibration), connected) }
    }

    @Test fun refusesAnImpossibleOrigin() {
        assertFailsWith<IllegalArgumentException> { Origin(fact, Source.Connection) }
        assertFailsWith<IllegalArgumentException> { Origin(fact, Source.VehicleFile, 1) }
        assertFailsWith<IllegalArgumentException> { Origin(fact, Source.VehicleFile, adapter = adapter) }
        assertFailsWith<IllegalArgumentException> { Fact.Discovery(car, " ", "bad") }
    }

    @Test fun printingNeverShowsTheValue() {
        assertFalse("private" in said("private").toString())
        assertFalse("private" in said("private").reopened().toString())
    }

    @Test fun aCarReplacesTheSameFactOfItsFile() {
        val file = Evidence.discovery("file", Origin(Fact.Discovery(car, ecu, "calibration"), Source.VehicleFile))
        assertEquals("car", assertIs<Evidence.Known<String>>(said("car").over(file)).value)
    }

    // From the adapter's text to evidence. The second reply is cut short.
    @Test fun worksFromTheRawReply() {
        fun page(line: String) = Evidence.of(
            ObdDecoder.readings(Protocol.Can11Fast.decode(listOf(line)), mapOf(0 to 4)).singleOrNull(),
            connected.copy(fact = Fact.Discovery(car, ecu, "support.00")), RequestItem(1, 0))
        val first = page("7E8 06 41 00 BE 3F A8 13")
        val lost = page("7E8 06 41 00 BE 3F")
        assertIs<Evidence.Invalid>(lost)
        assertEquals(listOf(0xBE, 0x3F, 0xA8, 0x13), assertIs<Evidence.Known<Map<Int, List<Int>>>>(lost.over(first)).value[0])
    }
}

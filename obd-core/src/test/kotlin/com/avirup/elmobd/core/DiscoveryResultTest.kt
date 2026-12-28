package com.avirup.elmobd.core

import kotlin.test.*

class DiscoveryResultTest {
    private val car = VehicleScope()
    private val can = Protocol.Can11Fast

    private fun DiscoveryResult.hears(page: Int, vararg lines: String, protocol: Protocol = can, at: Long = 1) =
        with(protocol, page, ObdDecoder.readings(protocol.decode(lines.toList()), mapOf(page to 4)), at, null)
    private fun first(vararg lines: String) = DiscoveryResult(car).hears(0, *lines)

    @Test fun onlyCurrentRespondersDriveDiscovery() {
        val saved = first("7E806410000100001", "7E9034100FF").reopened()
        assertTrue(saved.ecus.isEmpty())
        assertTrue(saved.unresolved.isEmpty())
        assertEquals(Source.LocalCopy, saved.support("7E8", 0x0C).origin?.source)
        val other = saved.hears(0, "7EA06410000100000")
        assertTrue(other.unresolved.isEmpty())
        assertEquals(listOf(0x20), other.hears(0, "7E806410000100001").unresolved)
    }

    @Test fun knowsNothingAtFirst() {
        val empty = DiscoveryResult(car)
        assertEquals(emptySet(), empty.ecus)
        assertEquals(emptyList(), empty.unresolved)
        assertSame(Evidence.NotAsked, empty.protocol)
        assertSame(Evidence.NotAsked, empty.support("7E8", 0x0C))
    }

    @Test fun followsWhatEachEcuAnnounces() {
        // The first ECU has another page, the second has not.
        val one = first("7E8064100BE3EB813", "7E9064100000C0000")
        assertEquals(setOf("7E8", "7E9"), one.ecus)
        assertEquals(can, assertIs<Evidence.Known<Protocol>>(one.protocol).value)
        assertEquals(listOf(0x20), one.unresolved)
        assertIs<Evidence.Known<Boolean>>(one.support("7E8", 0x0C))
        assertIs<Evidence.Unsupported>(one.support("7E9", 0x04))
        // An announced page is unknown until it arrives. A page that was not announced does not exist.
        assertSame(Evidence.NotAsked, one.support("7E8", 0x2F))
        for (pid in listOf(0x2F, 0x42)) assertIs<Evidence.Unsupported>(one.support("7E9", pid))
        assertSame(Evidence.NotAsked, one.support("7EA", 0x2F))
        val two = one.hears(0x20, "7E8064120A0000001", at = 7)
        assertEquals(listOf(0x40), two.unresolved)
        val support = assertIs<Evidence.Known<Boolean>>(two.support("7E8", 0x21))
        assertEquals(Origin(Fact.Support(car, "7E8", 0x21), Source.Connection, 7), support.origin)
        assertEquals(emptyList(), two.hears(0x40, "7E8064140A0000000").unresolved)
        // The old result is unchanged.
        assertEquals(listOf(0x20), one.unresolved)
    }

    // Missing, damaged and refused stay apart, and none of them means unsupported.
    @Test fun aMissingPageIsNeverUnsupported() {
        val one = first("7E8064100BE3EB813")
        for ((lines, expected) in listOf(
            emptyList<String>() to Evidence.NotAnswered::class, listOf("7E80641208000") to Evidence.Invalid::class,
            listOf("7E8037F0122") to Evidence.NotAnswered::class
        )) {
            val two = one.hears(0x20, *lines.toTypedArray())
            assertEquals(expected, two.support("7E8", 0x21)::class, "$lines")
            assertEquals(listOf(0x20), two.unresolved, "$lines")
            assertIs<Evidence.Known<Boolean>>(two.support("7E8", 0x0C))
        }
        val refused = one.hears(0x20, "7E8037F0112")
        assertEquals(0x12, assertIs<Evidence.NotAnswered>(refused.support("7E8", 0x21)).refusal)
        assertEquals(emptyList(), refused.unresolved)
        val retry = refused.reopened().hears(0, "7E8064100BE3EB813")
        assertEquals(listOf(0x20), retry.unresolved)
        assertSame(Evidence.NotAsked, retry.page("7E8", 0x20))
    }

    @Test fun aQuietEcuIsAskedAgainAndAFailureErasesNothing() {
        val both = first("7E8064100BE3EB813", "7E906410000000001")
        val half = both.hears(0x20, "7E8064120A0000000")
        assertIs<Evidence.NotAnswered>(half.page("7E9", 0x20))
        assertEquals(listOf(0x20), half.unresolved)
        val full = half.hears(0x20, "7E906412080000000")
        assertEquals(emptyList(), full.unresolved)
        assertIs<Evidence.Known<Boolean>>(full.support("7E8", 0x21))
        assertIs<Evidence.Known<Boolean>>(full.hears(0, "7E806410000").support("7E8", 0x0C))
    }

    @Test fun aDamagedLineIsNotAnEcu() {
        val result = first("7E8064100BE3EB813", "7EB0641")
        assertEquals(setOf("7E8"), result.ecus)
        assertEquals(listOf(0, 0x20), result.unresolved)
        assertSame(Evidence.NotAsked, first("7E80641").protocol)
        // "Not now" and "wait" are valid messages, so these ECUs exist.
        assertEquals(setOf("7E8", "7E9"), first("7E8037F0122", "7E9037F0178").hears(0).ecus)
    }

    @Test fun anotherProtocolStartsAgain() {
        val moved = first("7E8064100BE3EB813").hears(0, "18DAF110064100BE3EB813", protocol = Protocol.Can29Fast)
        assertEquals(setOf("18DAF110"), moved.ecus)
        assertEquals(Protocol.Can29Fast, assertIs<Evidence.Known<Protocol>>(moved.protocol).value)
    }

    @Test fun aShorterChainWithdrawsOnlyThatEcusLaterPages() {
        val old = first("7E806410000000001", "7E906410000000001")
            .hears(0x20, "7E806412080000001", "7E906412080000000")
            .hears(0x40, "7E806414040000000")
        val shorter = old.hears(0, "7E806410000000000", at = 2)
        assertIs<Evidence.Known<Boolean>>(old.support("7E8", 0x42))
        assertIs<Evidence.Known<Boolean>>(shorter.support("7E9", 0x21))
        assertEquals(2L, assertIs<Evidence.Unsupported>(shorter.support("7E8", 0x42)).origin.at)
        assertIs<Evidence.Unsupported>(shorter.hears(0x20, "7E8037F0112").support("7E8", 0x21))
        val reopened = shorter.hears(0, "7E806410000000001")
        assertEquals(listOf(0x20), reopened.unresolved)
        assertSame(Evidence.NotAsked, reopened.support("7E8", 0x21))
    }

    @Test fun aNewEcuCanAnnounceAPageBeforeItsFirstBitmapArrives() {
        val result = first("7E806410000000001").hears(0x20, "7E806412000000000", "7E906412000000001")
        assertEquals(listOf(0, 0x40), result.unresolved)
        assertIs<Evidence.NotAnswered>(result.hears(0x40).page("7E9", 0x40))
    }

    @Test fun unrelatedDataAndDamageCannotConfirmOrChangeTheProtocol() {
        val data = ObdDecoder.readings(can.decode(listOf("7E806412080000000")), mapOf(0x20 to 4))
        val result = DiscoveryResult(car).with(can, 0, data, 1, null)
        assertSame(Evidence.Invalid, result.page("7E8", 0))
        assertTrue(result.ecus.isEmpty())
        assertFailsWith<IllegalArgumentException> { result.with(can, 1, emptyList(), 2, null) }
        val known = first("7E806410000100000")
        assertSame(known, known.hears(0, "18DAF11006", protocol = Protocol.Can29Fast))
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.FoundBlock
import com.avirup.elmobd.vehicles.IdSet
import com.avirup.elmobd.vehicles.SearchEnd
import kotlin.test.*

class BlockCourseTest {
    // Asks everything and gives the wires in their order.
    private fun BlockCourse.run(limit: Int = Int.MAX_VALUE, answer: (Int) -> Probe): List<String> = buildList {
        while (size < limit) {
            val request = next() ?: break
            add(request.wire)
            take(request, answer(request.item))
        }
    }
    private val no = Probe.Refused(0x31)

    @Test fun aSmallServiceIsAskedCompletely() {
        val course = BlockCourse(BlockSearch("7E8", 0x21))
        val asked = course.run { if (it in 1..3) Probe.Block(20 + it) else no }
        assertEquals(254, asked.size)
        assertEquals(asked.size, asked.toSet().size)
        // Identity is asked for elsewhere.
        assertTrue("2180" !in asked && "2181" !in asked)
        assertEquals(listOf("2101" to 21, "2102" to 22, "2103" to 23), course.search.blocks.map { it.request to it.bytes })
        assertEquals(SearchEnd.Complete, course.search.end)
    }

    @Test fun aLargeServiceIsSampledAndEachHitIsExplored() {
        val course = BlockCourse(BlockSearch("7E8", 0x22))
        // A group that no sample begins, one with a gap, and one that no sample comes near.
        val there = (0x1235..0x1243) + listOf(0x2000, 0x2005) + 0xF40C + 0xFFFF
        val asked = course.run { if (it in there) Probe.Block(2) else no }
        val found = course.search.blocks.map { it.request.drop(2).toInt(16) }
        assertEquals(there.sorted() - 0xFFFF, found)
        assertTrue(asked.size in 4_000..6_000, "${asked.size}")
        assertEquals(asked.size, asked.toSet().size)
        assertTrue(asked.none { it.startsWith("22F18") || it.startsWith("22F19") })
        // The standard readings under new numbers come first.
        assertTrue(asked.first().startsWith("22F4"))
    }

    @Test fun aServiceThatTheEcuDoesNotHaveEndsAtOnce() {
        val course = BlockCourse(BlockSearch("7E8", 0x22))
        assertEquals(3, course.run { Probe.Refused(0x11) }.size)
        assertEquals(SearchEnd.NotOffered, course.search.end)
        // Never answered is something else.
        val quiet = BlockCourse(BlockSearch("7E8", 0x21))
        assertEquals(16, quiet.run { Probe.Silent }.size)
        assertEquals(SearchEnd.Silent, quiet.search.end)
        // One refused ID says nothing about the others.
        val picky = BlockCourse(BlockSearch("7E8", 0x21))
        assertEquals(254, picky.run { if (it == 0) Probe.Refused(0x11) else no }.size)
        assertEquals(SearchEnd.Complete, picky.search.end)
    }

    @Test fun aLockedOrEmptyBlockIsNotCountedAsFound() {
        val course = BlockCourse(BlockSearch("7E8", 0x21))
        course.run { if (it == 1) Probe.Refused(0x33) else if (it == 2) Probe.Block(0) else no }
        assertEquals(IdSet.of(listOf(1)), course.search.locked)
        assertTrue(course.search.blocks.isEmpty())
    }

    @Test fun aStoppedSearchGoesOnAndKeepsItsBlocks() {
        val there = 0x1235..0x1243
        fun answer(id: Int) = if (id in there) Probe.Block(2) else no
        val whole = BlockCourse(BlockSearch("7E8", 0x22)).also { it.run(answer = ::answer) }.search
        // Also in the middle of a group.
        for (stop in listOf(10, 200, 1_700, 1_705, 1_712, 3_000)) {
            val first = BlockCourse(BlockSearch("7E8", 0x22)).also { it.run(stop, ::answer) }.search
            assertNull(first.end)
            assertEquals(whole.blocks, BlockCourse(first).also { it.run(answer = ::answer) }.search.blocks, "$stop")
        }
    }

    @Test fun aFullCheckAsksOnlyTheRest() {
        val quick = BlockCourse(BlockSearch("7E8", 0x22)).also { course -> course.run { no } }.search
        assertEquals(SearchEnd.Complete, quick.end)
        val rest = quick.toAsk(FullCheck(0))
        assertEquals(idCount(0x22), quick.tried.size + rest)
        assertEquals(0x10000 - 32, idCount(0x22))
        val course = BlockCourse(quick, FullCheck(0))
        // 1235 stands alone, so the quick search missed it.
        val asked = course.run { if (it == 0x1235) Probe.Block(4) else no }
        assertEquals(rest, asked.size)
        assertEquals(asked.sorted(), asked)
        assertTrue(asked.none { it.drop(2).toInt(16) in quick.tried })
        assertEquals(listOf(FoundBlock("221235", 4)), course.search.blocks)
        assertEquals(0, course.search.toAsk(FullCheck(0)))
        assertEquals(SearchEnd.Complete, course.search.end)
    }

    @Test fun aFullCheckGoesOnWhereItWasStopped() {
        val first = BlockCourse(BlockSearch("7E8", 0x22), FullCheck(0x8000)).also { course -> course.run(100) { no } }.search
        assertEquals(0x8064, first.at)
        assertFalse(first.again)
        val next = BlockCourse(first, FullCheck(first.at))
        assertEquals("228064", next.next()?.wire)
        // From the beginning it still leaves out what was tried.
        val all = BlockCourse(first, FullCheck(0)).run { no }
        assertEquals(idCount(0x22) - 100, all.size)
    }

    @Test fun onlyAThoroughCheckAsksAgain() {
        val before = BlockSearch("7E8", 0x21, listOf(FoundBlock("2101", 9), FoundBlock("2102", 6)), IdSet.of(listOf(3)), IdSet.of(0..0xFF), SearchEnd.Complete)
        assertTrue(BlockCourse(before, FullCheck(0)).run { no }.isEmpty())
        val course = BlockCourse(before, FullCheck(0, again = true))
        fun answer(id: Int) = when (id) { 1 -> Probe.Block(12); 3 -> Probe.Block(5); else -> no }
        assertEquals(10, course.run(10, ::answer).size)
        assertTrue(course.search.again)
        assertEquals(10, course.search.at)
        assertEquals(244, course.run(answer = ::answer).size)
        val after = course.search
        // 2101 has a new length, 2102 stays although it did not answer, and 2103 is no longer locked.
        assertEquals(listOf("2101" to 12, "2102" to 6, "2103" to 5), after.blocks.map { it.request to it.bytes })
        assertEquals(IdSet.None, after.locked)
        assertFalse(after.again)
        assertEquals(0, after.at)
    }

    @Test fun aDamagedReplyIsAskedAgainLater() {
        val first = BlockCourse(BlockSearch("7E8", 0x21)).also { course -> course.run { if (it == 5) Probe.Damaged else no } }.search
        assertEquals(1, first.toAsk(FullCheck(0)))
        assertEquals(listOf("2105"), BlockCourse(first, FullCheck(0)).run { no })
    }

    @Test fun aFullCheckGoesOnInSilence() {
        assertEquals(idCount(0x21), BlockCourse(BlockSearch("7E8", 0x21), FullCheck(0)).run { Probe.Silent }.size)
        // Unless the ECU says that it does not have the service.
        assertEquals(3, BlockCourse(BlockSearch("7E8", 0x22), FullCheck(0x100)).run { Probe.Refused(0x7F) }.size)
    }

    @Test fun aStandardReadingIsRecognisedUnderItsNewNumber() {
        assertEquals(0x0C, standardOf(RequestItem(0x22, 0xF40C)))
        assertNull(standardOf(RequestItem(0x22, 0xF50C)))
        assertNull(standardOf(RequestItem(0x21, 0x0C)))
    }
}

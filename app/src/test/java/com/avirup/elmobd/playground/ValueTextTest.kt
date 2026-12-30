package com.avirup.elmobd.playground

import com.avirup.elmobd.engine.*
import com.avirup.elmobd.vehicles.ValuePlace
import java.util.Locale
import kotlin.test.*

class ValueTextTest {
    @Test fun aPlaceIsNamedInBytesAndBits() {
        assertEquals("Block 2101, bytes 7–8", ValuePlace("7E8", "2101", 56, 16, true).title)
        assertEquals("Block 2101, byte 25", ValuePlace("7E8", "2101", 200, 8).title)
        assertEquals("Block 2103, byte 5, bit 3", ValuePlace("7E8", "2103", 43, 1).title)
    }

    @Test fun aFormulaReadsLikeOne() {
        assertEquals("raw × 0.75 − 48", Formula(0.75, -48.0).text(Locale.ENGLISH))
        assertEquals("raw", Formula(1.0, 0.0).text(Locale.ENGLISH))
        assertEquals("raw + 5", Formula(1.0, 5.0).text(Locale.ENGLISH))
    }

    @Test fun theCheckPassesOnlyWhenEverythingWasFound() {
        val place = ValuePlace("7E8", "2101", 0, 8)
        fun value(result: HiddenResult) = HiddenValue("engine.rpm", "Engine speed", place, null, null, result)
        assertTrue(verdict(listOf(value(HiddenResult.Found))).startsWith("Passed"))
        assertTrue(verdict(listOf(value(HiddenResult.Found), value(HiddenResult.NotTested))).startsWith("Not finished. 1 of 2"))
        assertTrue(verdict(listOf(value(HiddenResult.OtherPlace), value(HiddenResult.NotTested))).startsWith("Not passed"))
        assertTrue(verdict(emptyList()).startsWith("This car gives no answers"))
    }

    @Test fun theLineEndsWithTheNewestRecording() {
        val replies = (0 until 200).map { RecordedReply(1, it * 1_000L, it * 1_000L + 90, "7E8", "2101", TripOutcome.Value, listOf(it)) }
        val value = CandidateValues.of(listOf(replies, replies.take(90))).values.single()
        val (trace, minutes) = recordedTrace(value.moments, value.values, value.moments.at.last(), 2.0, 1.0)
        assertEquals(90, trace.points.size)
        assertEquals(2, minutes)
        assertFalse(trace.points.first().joined)
        assertEquals(179.0, trace.points.last().value)
    }
}

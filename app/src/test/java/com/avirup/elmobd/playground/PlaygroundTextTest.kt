package com.avirup.elmobd.playground

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.engine.*
import java.util.Locale
import kotlin.test.*

class PlaygroundTextTest {
    @Test fun theReasonWhyNothingCanBeRecordedIsNamed() {
        val ready = PlaygroundState(opened = true, ready = true)
        val trip = TripState(opened = true)
        assertNull(watchProblem(ready, trip, true, true))
        assertEquals("Stop recording the trip first.", watchProblem(ready, trip.copy(phase = TripPhase.Recording), true, true))
        assertEquals("Wait for the diagnostic scan.", watchProblem(ready, trip.copy(scanning = true), true, true))
        assertEquals("Connect to the car first.", watchProblem(ready, trip, false, true))
        assertEquals("Discovering car…", watchProblem(ready, trip, true, false))
        assertNotNull(watchProblem(ready.copy(opened = false), trip, true, true))
        // Its own recording is no problem.
        assertNull(watchProblem(ready.copy(phase = PlaygroundPhase.Waiting), trip, false, false))
    }

    @Test fun aBlockSaysWhatTheEcuDid() {
        assertEquals("Waiting for the first reply", words(null))
        assertEquals("1 of 3 bytes changed", words(LiveBlock(listOf(1, 2, 3), TripOutcome.Value, setOf(1), emptySet())))
        val answers = TripOutcome.entries.map { words(LiveBlock(emptyList(), it, emptySet(), emptySet())) }
        assertTrue(answers.none { it.isBlank() })
        assertNotEquals(words(LiveBlock(emptyList(), TripOutcome.Refused, emptySet(), emptySet())),
            words(LiveBlock(emptyList(), TripOutcome.NoAnswer, emptySet(), emptySet())))
        assertEquals("2.9 replies a second", rate(2.94, Locale.ENGLISH))
    }

    @Test fun onlyBlocksOnCanAreOffered() {
        val ecu = MapEcu("7E8", "Engine", true, true, true, emptyList(), listOf(MapBlock(RequestItem(0x21, 1), 38, emptyList(), emptyList())))
        val map = CarMap(listOf(ecu))
        assertEquals("7E8/2101", map.blocks(Protocol.Can11Fast).single().mark)
        assertTrue(map.blocks(Protocol.KwpFastStart).isEmpty())
    }

    @Test fun anEarlyEndIsExplained() {
        val header = RecordingHeader("one", null, "Example", "", 5, "7E8")
        val stopped = BlockRecording(header, 2_000, TripEnd.Stopped, 0, listOf(RecordedRequest("7E8", "2101", 6, 1), RecordedRequest("7E8", "010C", 4, 0)))
        assertNull(stopped.ending)
        assertEquals("Recording", stopped.title)
        assertEquals(10, stopped.replies)
        assertEquals(listOf("Block 2101", "Reading 0C"), stopped.requests.map { it.title })
        assertEquals("Ended early: connection lost.", stopped.copy(end = TripEnd.Lost).ending)
        assertNotNull(stopped.copy(end = TripEnd.Interrupted).ending)
    }
}

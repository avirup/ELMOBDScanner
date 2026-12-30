package com.avirup.elmobd.ui

import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import kotlin.test.*

class RecordingControlsTest {
    @Test fun countdownRoundsUpAndDisappearsWhileSaving() {
        val waiting = TripState(TripPhase.Waiting, remaining = 299_001)
        assertEquals("Automatic stop in ${elapsed(300_000)}", countdown(waiting))
        assertTrue(recordingStatus(waiting).contains(TripPhase.Waiting.label))
        assertNull(countdown(waiting.copy(phase = TripPhase.Saving)))
        assertNull(countdown(waiting.copy(phase = TripPhase.Recording, remaining = null)))
    }

    @Test fun recordingMessagesSurviveDisconnectAndTakePriorityOverReadiness() {
        val state = TripState(message = "Low storage")
        assertEquals(state.message, recordingHint(state, false, false))
        assertEquals(state.message, recordingHint(state.copy(ready = true), true, true))
        assertEquals("Discovering car…", recordingHint(TripState(), true, false))
        assertNull(recordingHint(TripState(ready = true), true, true))
        assertEquals("Wait for the diagnostic scan", recordingHint(TripState(opened = true, scanning = true), true, true))
        assertEquals("The Playground is running", recordingHint(TripState(opened = true, exploring = true), true, true))
    }

    @Test fun aRoughLengthDropsTheSeconds() {
        assertEquals("0 s", roughly(0))
        assertEquals("59 s", roughly(59_999))
        assertEquals("1 min", roughly(60_000))
        assertEquals("59 min", roughly(3_599_999))
        assertEquals("1 h 29 min", roughly(5_382_000))
        assertEquals("2 h 0 min", roughly(7_200_000))
    }
}

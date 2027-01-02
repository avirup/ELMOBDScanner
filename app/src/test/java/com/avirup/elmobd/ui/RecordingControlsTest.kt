package com.avirup.elmobd.ui

import com.avirup.elmobd.engine.LinkLoss
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import kotlin.test.*

class RecordingControlsTest {
    @Test fun countdownRoundsUpAndDisappearsWhileSaving() {
        val waiting = TripState(TripPhase.Waiting, remaining = 299_001)
        assertEquals("Automatic stop in ${elapsed(300_000)}", countdown(waiting))
        assertEquals("5:00", minutesLeft(waiting))
        assertEquals("0:00", minutesLeft(waiting.copy(remaining = -5)))
        assertNull(minutesLeft(waiting.copy(phase = TripPhase.Saving)))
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

    @Test fun theLiveButtonConnectsRecordsAndStops() {
        val lost = ScannerState.Reconnecting(LinkLoss.Disconnected)
        assertEquals(LiveTask.Connect, liveTask(TripState(), ScannerState.Disconnected))
        assertEquals(LiveTask.Connect, liveTask(TripState(), lost))
        // A lost connection does not take Stop away.
        assertEquals(LiveTask.Stop, liveTask(TripState(TripPhase.Recording), lost))
    }

    @Test fun connectNeedsBluetoothAndNoOtherTry() {
        val failed = ScannerState.Failed(LinkLoss.Unreachable)
        assertTrue(canConnect(PhoneState.Ready, ScannerState.Disconnected))
        assertTrue(canConnect(PhoneState.Ready, failed))
        for (phone in PhoneState.entries - PhoneState.Ready) assertFalse(canConnect(phone, failed), phone.name)
        for (busy in listOf(ScannerState.Connecting, ScannerState.Closing, ScannerState.Reconnecting(LinkLoss.Disconnected)))
            assertFalse(canConnect(PhoneState.Ready, busy), busy.toString())
    }
}

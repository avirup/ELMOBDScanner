package com.avirup.elmobd.dashboard

import com.avirup.elmobd.engine.LinkLoss
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.PhoneState
import kotlin.test.*

class DashboardHeaderTest {
    private fun status(trip: TripState, connection: ScannerState, phone: PhoneState = PhoneState.Ready) = headerStatus(trip, connection, phone, true)

    @Test fun wordsGoBesideTheCamera() {
        assertEquals(HeaderPlace(0, 190), headerPlace(340, 150, 108, null))
        assertEquals(HeaderPlace(0, 155), headerPlace(340, 150, 108, Hole(155, 185, 32)))
    }

    @Test fun aCameraInTheWayMovesTheHeaderBelowIt() {
        // In the left corner, in the right corner, and too wide for the buttons beside it.
        for (hole in listOf(Hole(5, 35, 32), Hole(300, 330, 32), Hole(120, 220, 32)))
            assertEquals(HeaderPlace(32, 190), headerPlace(340, 150, 108, hole), hole.toString())
    }

    @Test fun aTripComesBeforeTheConnection() {
        val lost = ScannerState.Reconnecting(LinkLoss.Disconnected)
        val trip = TripState(TripPhase.Recording)
        assertEquals(HeaderStatus("Connection lost", Tone.Attention), status(trip, lost))
        assertEquals(HeaderStatus("Stops in 4:32", Tone.Attention), status(trip.copy(phase = TripPhase.Waiting, remaining = 271_500), lost))
        assertEquals(HeaderStatus("Saving trip", Tone.Attention), status(trip.copy(phase = TripPhase.Saving, remaining = 1), lost))
    }

    @Test fun withoutATripTheConnectionIsNamed() {
        assertEquals(HeaderStatus("Disconnected", Tone.Idle), status(TripState(), ScannerState.Disconnected))
        assertEquals(HeaderStatus("Bluetooth is off", Tone.Idle), status(TripState(), ScannerState.Disconnected, PhoneState.Off))
        assertEquals(HeaderStatus("Connecting", Tone.Attention), status(TripState(), ScannerState.Connecting))
    }
}

package com.avirup.elmobd.dashboard

import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.PhoneState
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.minutesLeft
import com.avirup.elmobd.ui.panel

internal enum class Tone { Recording, Ready, Attention, Idle }

internal data class HeaderStatus(val text: String, val tone: Tone)

// Two or three words, because the line is narrow. A trip comes before the connection.
internal fun headerStatus(trip: TripState, connection: ScannerState, phone: PhoneState, identified: Boolean): HeaderStatus {
    fun attention(text: String) = HeaderStatus(text, Tone.Attention)
    val left = minutesLeft(trip)
    return when {
        trip.phase == TripPhase.Saving -> attention("Saving trip")
        left != null -> attention("Stops in $left")
        trip.active && connection !is ScannerState.Connected -> attention("Connection lost")
        trip.phase == TripPhase.Starting -> attention("Starting")
        trip.phase == TripPhase.Waiting -> attention("Waiting for the car")
        trip.active -> HeaderStatus("Recording", Tone.Recording)
        connection.car is CarState.Answering -> when {
            trip.scanning -> attention("Scan running")
            trip.ready -> HeaderStatus("Ready to record", Tone.Ready)
            !identified -> attention("Discovering car…")
            else -> attention("Preparing…")
        }
        connection.car is CarState.Quiet -> attention("No answer")
        connection == ScannerState.Disconnected || connection is ScannerState.Failed ->
            HeaderStatus(panel(phone, connection, "", null).title, Tone.Idle)
        else -> attention(panel(phone, connection, "", null).title)
    }
}

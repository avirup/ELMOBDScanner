package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import kotlin.time.Duration

// A fresh budget and hint for each explicit connect. Only automatic retries inherit observations.
internal class Recovery(hint: Protocol?) {
    var hint = hint
        private set
    var reached = false
    var canBlocked = false
        private set
    private var worked = false
    private var losses = 0
    val reset get() = !worked && reached && losses == FIRST_TRIES

    fun ended(session: ScannerSession, elapsed: Duration) {
        canBlocked = session.canBlocked
        hint = session.lastProtocol ?: hint
        val ready = session.readyAt ?: return
        if (!worked || elapsed - ready >= Timing.HELD) losses = 0
        worked = true
    }

    fun after(reason: LinkLoss): ScannerState {
        losses++
        return when {
            worked && losses <= RECONNECTS -> ScannerState.Reconnecting(reason)
            !worked && (losses < FIRST_TRIES || reset) -> ScannerState.Connecting
            else -> ScannerState.Failed(reason, worked)
        }
    }

    private companion object {
        const val FIRST_TRIES = 2
        const val RECONNECTS = 3
    }
}

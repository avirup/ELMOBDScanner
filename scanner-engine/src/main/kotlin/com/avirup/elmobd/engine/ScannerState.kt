package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Firmware

// What a screen can show. The adapter's connection and the car are separate.
sealed interface ScannerState {
    // Also means that the Bluetooth link is free.
    data object Disconnected : ScannerState
    // The session has ended but the transport is still releasing its resources.
    data object Closing : ScannerState
    // Until the adapter has accepted its settings.
    data object Connecting : ScannerState
    @ConsistentCopyVisibility
    data class Connected internal constructor(val firmware: Firmware?, val car: CarState, internal val session: ScannerSession) : ScannerState
    data class Reconnecting(val after: LinkLoss) : ScannerState
    // Nothing more happens by itself. Connecting again is the retry.
    data class Failed(val reason: LinkLoss) : ScannerState
}

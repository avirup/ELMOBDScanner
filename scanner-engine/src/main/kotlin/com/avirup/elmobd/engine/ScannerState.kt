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
    // "waiting" stays true while a silent car is searched for again, so that a screen need not change its words each time.
    @ConsistentCopyVisibility
    data class Connected internal constructor(val firmware: Firmware?, val car: CarState, internal val session: ScannerSession,
                                              val waiting: Boolean = false) : ScannerState
    data class Reconnecting(val after: LinkLoss) : ScannerState
    // Nothing more happens by itself. Connecting again is the retry. "worked" is true when the adapter was ready before.
    data class Failed(val reason: LinkLoss, val worked: Boolean = false) : ScannerState
}

// This connection has worked. A first attempt that never finished does not count.
val ScannerState.established get() = this is ScannerState.Connected || this is ScannerState.Reconnecting ||
    this is ScannerState.Failed && worked

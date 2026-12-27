package com.avirup.elmobd.engine

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

// Hands events to the caller's sink in order. A slow or broken sink never holds up a command.
// Events that do not fit are dropped, and the log says how many.
internal class EventLog(scope: CoroutineScope, dispatcher: CoroutineDispatcher, sink: (WireEvent) -> Unit) {
    private val waiting = Channel<WireEvent>(LIMIT)
    private var dropped = 0

    init {
        scope.launch(dispatcher) {
            for (event in waiting) {
                try {
                    sink(event)
                } catch (_: Exception) {
                    // Best effort. The next event may still work.
                }
            }
        }
    }

    @Synchronized fun add(event: WireEvent) {
        if (dropped > 0) {
            val gap = WireEvent(event.at, WireEvent.Kind.Note, "$dropped events lost")
            if (waiting.trySend(gap).isSuccess) dropped = 0
        }
        if (dropped > 0 || waiting.trySend(event).isFailure) dropped++
    }

    internal companion object { const val LIMIT = 128 }
}

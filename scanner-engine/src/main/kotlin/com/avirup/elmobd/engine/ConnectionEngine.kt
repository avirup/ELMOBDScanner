package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// Keeps one adapter connected and recovers it within fixed limits. One engine for the whole app.
class ConnectionEngine(scope: CoroutineScope, private val time: TimeSource) {
    // Not a data class, so connecting to the same adapter again counts as a new wish.
    private class Target(val transports: TransportFactory, val hint: Protocol?)
    private class Ended(val reason: LinkLoss, val opened: Boolean = false, val worked: Boolean = false,
                        val held: Boolean = false, val canBlocked: Boolean = false)

    private val wanted = MutableStateFlow<Target?>(null)
    private val status = MutableStateFlow<ScannerState>(ScannerState.Disconnected)
    private val current = MutableStateFlow<ScannerSession?>(null)

    val state: StateFlow<ScannerState> = status.asStateFlow()
    // Null unless the adapter is ready. Each connection has a new one, and requests never move to the next.
    val session: StateFlow<ScannerSession?> = current.asStateFlow()

    init {
        // The previous connection has completely ended before the next wish is handled.
        scope.launch {
            try {
                wanted.collectLatest { target ->
                    // Another request may have superseded this one while the old socket was closing.
                    if (target !== wanted.value) return@collectLatest
                    if (target == null) status.value = ScannerState.Disconnected else keep(target)
                }
            } finally {
                status.value = ScannerState.Disconnected
            }
        }
    }

    // Also the retry after a failure. Replaces any other connection. The hint is the protocol to try first.
    fun connect(transports: TransportFactory, hint: Protocol? = null) { wanted.value = Target(transports, hint) }

    fun disconnect() { wanted.value = null }

    private suspend fun keep(target: Target) {
        var worked = false
        var canBlocked = false
        var reset = false
        var reached = false
        // Since the adapter first worked, or last worked for a full minute.
        var losses = 0
        status.value = ScannerState.Connecting
        while (true) {
            val ended = connectOnce(target, canBlocked, reset)
            canBlocked = ended.canBlocked
            if (ended.held || (ended.worked && !worked)) losses = 0
            reached = reached || ended.opened
            worked = worked || ended.worked
            losses++
            // A first connection is tried twice, then once more with a reset if the adapter can be reached.
            reset = !worked && losses == FIRST_TRIES && reached
            val exhausted = if (worked) losses > RECONNECTS else losses >= FIRST_TRIES && !reset
            if (exhausted) {
                status.value = ScannerState.Failed(ended.reason)
                return
            }
            status.value = if (worked) ScannerState.Reconnecting(ended.reason) else ScannerState.Connecting
            delay(if (ended.reason == LinkLoss.Asleep) Timing.ASLEEP else Timing.RECONNECT)
        }
    }

    // Returns or throws only after its transport is closed and its reader has stopped.
    private suspend fun connectOnce(target: Target, canBlocked: Boolean, reset: Boolean): Ended {
        val unreachable = Ended(LinkLoss.Unreachable, canBlocked = canBlocked)
        val transport = try {
            target.transports.create()
        } catch (_: IOException) {
            return unreachable
        }
        try {
            try {
                withTimeoutOrNull(Timing.CONNECT) { transport.open() } ?: return unreachable
            } catch (_: IOException) {
                return unreachable
            }
            return runSession(transport, target.hint, canBlocked, reset)
        } finally {
            // The session publisher has stopped, so it cannot put an old session back.
            current.value = null
            if (status.value is ScannerState.Connected) status.value = ScannerState.Closing
            transport.close()
            withContext(NonCancellable) { transport.awaitClosed() }
        }
    }

    private suspend fun runSession(transport: Transport, hint: Protocol?, canBlocked: Boolean, reset: Boolean): Ended =
        coroutineScope {
            val link = CommandExecutor(transport, this, time)
            // Neither setup nor time spent shutting down counts towards a stable minute.
            val lostAt = CompletableDeferred<Duration>()
            link.lost.invokeOnCompletion { lostAt.complete(link.elapsed) }
            link.start()
            val session = ScannerSession(link, hint, canBlocked, reset)
            launch {
                session.ready.first { it }
                if (link.lost.isCompleted) return@launch
                current.value = session
                session.car.collect { status.value = ScannerState.Connected(session.firmware, it) }
            }
            try {
                val reason = session.run()
                val readyAt = session.readyAt
                val held = readyAt != null && lostAt.await() - readyAt >= Timing.HELD
                Ended(reason, opened = true, worked = readyAt != null, held = held, canBlocked = session.canBlocked)
            } finally {
                transport.close()
                coroutineContext.cancelChildren()
            }
        }

    private companion object {
        const val FIRST_TRIES = 2
        const val RECONNECTS = 3
    }
}

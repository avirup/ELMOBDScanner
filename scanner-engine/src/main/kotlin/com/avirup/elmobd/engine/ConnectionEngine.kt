package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import java.io.IOException
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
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

// One engine per app. A new target (even the same adapter) is an explicit retry.
internal class ConnectionEngine(scope: CoroutineScope, private val time: TimeSource,
                       logDispatcher: CoroutineDispatcher = Dispatchers.IO, log: ((WireEvent) -> Unit)? = null) {
    private class Target(val transports: TransportFactory, val hint: Protocol?, val slot: VehicleSlot)
    private val events = log?.let { EventLog(scope, logDispatcher, it) }
    private val began = time.markNow()
    private val wanted = MutableStateFlow<Target?>(null)
    private val status = MutableStateFlow<ScannerState>(ScannerState.Disconnected)
    private var releasing: Transport? = null
    private var failedTarget: Target? = null

    val state: StateFlow<ScannerState> = status.asStateFlow()

    init {
        scope.launch {
            try {
                wanted.collectLatest { target ->
                    if (target !== wanted.value) return@collectLatest
                    if (target == null) leave() else if (available(target)) keep(target)
                }
            } finally {
                if (releasing == null) status.value = ScannerState.Disconnected
            }
        }
    }

    // Nobody knows yet which car this is, so it gets a new scope.
    fun connect(transports: TransportFactory, hint: Protocol? = null, slot: VehicleSlot = VehicleSlot()) {
        wanted.value = Target(transports, hint, slot)
    }
    fun disconnect() { wanted.value = null }

    // A slow release has been reported by now, but the link still counts as in use until it ends.
    private suspend fun leave() {
        if (releasing != null && status.value !is ScannerState.Failed) {
            status.value = ScannerState.Closing
            release(null)
        }
        releasing?.awaitClosed()
        freed()
        status.value = ScannerState.Disconnected
    }

    private suspend fun available(target: Target): Boolean {
        if (releasing == null) return true
        // This target has already waited for the old link.
        if (target === failedTarget) return false
        status.value = ScannerState.Connecting
        return release(target)
    }

    private suspend fun keep(target: Target) {
        val recovery = Recovery(target.hint)
        status.value = ScannerState.Connecting
        while (target === wanted.value) {
            note(if (recovery.reset) "Connecting with reset" else "Connecting")
            val reason = connectOnce(target, recovery)
            if (releasing != null) return
            if (status.value is ScannerState.Failed) return
            if (recovery.extended) {
                if (withTimeoutOrNull(Timing.RETRY) { target.slot.recording.first { !it } } != null ||
                    !target.slot.recording.value) {
                    status.value = ScannerState.Failed(reason, worked = true)
                    return
                }
            } else delay(if (reason == LinkLoss.Asleep) Timing.ASLEEP else Timing.RECONNECT)
        }
    }

    private suspend fun connectOnce(target: Target, recovery: Recovery): LinkLoss {
        fun ended(reason: LinkLoss): LinkLoss {
            note("Connection ended: $reason")
            status.value = recovery.after(reason, target.slot.recording.value)
            return reason
        }
        val transport = try {
            target.transports.create()
        } catch (_: IOException) {
            return ended(LinkLoss.Unreachable)
        }
        try {
            try {
                withTimeoutOrNull(Timing.CONNECT) { transport.open() } ?: return ended(LinkLoss.Unreachable)
            } catch (_: IOException) {
                return ended(LinkLoss.Unreachable)
            }
            recovery.reached = true
            return coroutineScope {
                val offset = began.elapsedNow()
                val link = CommandExecutor(transport, this, time) {
                    events?.add(WireEvent(offset + it.at, it.kind, it.text))
                }
                link.start()
                val scanner = ScannerSession(link, recovery.hint, recovery.canBlocked, recovery.reset, target.slot) {
                    if (target === wanted.value) status.value = it
                }
                try {
                    val reason = scanner.run()
                    recovery.ended(scanner, link.elapsed)
                    ended(reason)
                } finally {
                    link.close()
                    coroutineContext.cancelChildren()
                }
            }
        } finally {
            releasing = transport
            transport.close()
            withContext(NonCancellable) { release(target) }
        }
    }

    // A timeout leaves ownership with the old transport. Retry checks release before creating another.
    private suspend fun release(target: Target?): Boolean = coroutineScope {
        val old = checkNotNull(releasing)
        val switching = launch(start = CoroutineStart.UNDISPATCHED) {
            wanted.first { it !== target }
            status.value = ScannerState.Closing
        }
        val done = try {
            withTimeoutOrNull(Timing.RELEASE) { old.awaitClosed() } != null
        } finally {
            switching.cancelAndJoin()
        }
        if (done) {
            freed()
        } else {
            failedTarget = wanted.value
            status.value = ScannerState.Failed(LinkLoss.ReleaseTimeout)
            note("Transport release timed out")
        }
        done
    }

    private fun freed() {
        releasing = null
        failedTarget = null
    }

    private fun note(text: String) { events?.add(WireEvent(began.elapsedNow(), WireEvent.Kind.Note, text)) }
}

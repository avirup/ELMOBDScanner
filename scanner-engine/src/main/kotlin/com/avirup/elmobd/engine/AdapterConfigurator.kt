package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.Protocol
import kotlinx.coroutines.delay

sealed interface Setup {
    // With a new search, the next car request looks for the protocol and needs the long time limit.
    data class Ready(val newSearch: Boolean) : Setup
    // Without headers nobody can tell which ECU answered.
    data object HeadersRefused : Setup
    // Usually bad power.
    data object KeepsRestarting : Setup
    class Lost(val result: ExchangeResult<Nothing>) : Setup
}

// Prepares the adapter and remembers what it has been told. Each connection gets its own, so a new
// connection sends everything again. Only the queue's worker may call it.
class AdapterConfigurator(private val link: CommandExecutor, canBlocked: Boolean = false) {
    // This fault outlives the connection, so the next configurator must be told about it.
    @Volatile private var clearedFaults = if (canBlocked) -1L else 0L
    val canBlocked get() = link.canFaults > clearedFaults
    @Volatile var firmware: Firmware? = null
        private set

    // Whether each command was accepted. A refused one is asked for once more, then never again.
    private val settled = mutableMapOf<String, Boolean>()
    private val retried = mutableSetOf<String>()
    private var search: String? = null
    private var forgot = false

    internal fun validate(command: Command<*>) {
        require(command.shareable || command === AdapterCommands.reset) { "Use prepare for adapter settings" }
    }

    // Settings go through prepare so a caller cannot bypass ATM0 or invalidate the cached search.
    suspend fun <T> execute(command: Command<T>): ExchangeResult<T> {
        validate(command)
        return link.execute(command).also {
            if (it.restarted || command === AdapterCommands.reset) invalidate()
            // A busy adapter answers the rest of the reset too. That prompt must not answer the next command.
            if (command === AdapterCommands.reset && it.stopped) delay(Timing.SETTLE)
        }
    }

    private fun invalidate() {
        settled.clear()
        retried.clear()
        search = null
        firmware = null
    }

    // A fault from before this connection is unknown, and it hides CAN cars from the search. Tried once.
    internal suspend fun forgetUnseenFaults(): ExchangeResult<Boolean>? {
        if (forgot) return null
        forgot = true
        val faultsBefore = link.canFaults
        val result = link.execute(AdapterCommands.forgetFaults)
        if (result.restarted) invalidate()
        if (result is ExchangeResult.Replied) {
            if (result.exchange.value) clearedFaults = faultsBefore
            if (result.exchange.reply.error == AdapterError.Stopped) delay(Timing.SETTLE)
        }
        return result
    }

    // Sends only what is missing. The hint is the protocol to try first.
    suspend fun prepare(hint: Protocol? = null): Setup {
        var restarts = 0
        var newSearch = false
        while (true) {
            val refused = settled[AdapterCommands.headersOn.wire] == false
            val command = if (refused) null else missing(hint)
            val faultsBefore = link.canFaults
            val result = (if (command != null) link.execute(command) else link.checkPending())
                ?: return if (refused) Setup.HeadersRefused else Setup.Ready(newSearch)
            val failure = result.failure
            if (result.restarted) {
                invalidate()
                if (++restarts > RESTARTS) return Setup.KeepsRestarting
            } else if (failure != null) {
                return Setup.Lost(failure)
            } else if (result is ExchangeResult.Replied) {
                val exchange = result.exchange
                if (settle(exchange, faultsBefore)) newSearch = true
                // STOPPED can be followed by a second prompt even on the last attempt.
                if (exchange.reply.error != AdapterError.Stopped) continue
            }
            delay(Timing.SETTLE)
        }
    }

    private fun missing(hint: Protocol?): Command<*>? =
        basics.firstOrNull { it.wire !in settled }
            ?: AdapterCommands.forgetFaults.takeIf { canBlocked && settled[it.wire] != false }
            ?: protocol(hint).takeIf { it.wire != search }

    // With its memory on, an adapter would save the hint for good.
    private fun protocol(hint: Protocol?): Command<Boolean> {
        if (hint == null || settled[AdapterCommands.memoryOff.wire] != true) return AdapterCommands.automaticProtocol
        val hinted = AdapterCommands.protocolHint(hint.code)
        return if (settled[hinted.wire] == false) AdapterCommands.automaticProtocol else hinted
    }

    // Only a completed protocol selection starts a new search.
    private fun settle(exchange: Exchange<*>, faultsBefore: Long): Boolean {
        val command = exchange.command
        val value = exchange.value
        val accepted = value is Firmware || value == true
        if (!accepted && retried.add(command.wire)) return false
        settled[command.wire] = accepted
        if (value is Firmware) firmware = value
        if (command in basics) return false
        if (command === AdapterCommands.forgetFaults) {
            // A newer fault may already have arrived behind the acknowledgement.
            if (accepted) clearedFaults = faultsBefore
            forgot = true
            return false
        }
        // A refused hint falls back to automatic search. Older adapters search automatically anyway.
        if (!accepted && command !== AdapterCommands.automaticProtocol) return false
        search = command.wire
        return true
    }

    private companion object {
        const val RESTARTS = 3
        // Echo first, so later replies are clean. Headers show which ECU answered.
        val basics = listOf(AdapterCommands.echoOff, AdapterCommands.identify, AdapterCommands.lineFeedsOff,
            AdapterCommands.spacesOff, AdapterCommands.headersOn, AdapterCommands.memoryOff)
    }
}

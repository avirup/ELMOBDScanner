package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ReadCommand
import kotlinx.coroutines.delay

internal sealed interface Setup {
    // With a new search, the next car request looks for the protocol and needs the long time limit.
    data class Ready(val newSearch: Boolean) : Setup
    class Lost(val result: ExchangeResult.Failure) : Setup
}

// Prepares the adapter and remembers what it has been told. Each connection gets its own, so a new
// connection sends everything again. Only the queue's worker may call it.
internal class AdapterConfigurator(private val link: CommandExecutor, canBlocked: Boolean = false) {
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
    // The only ECU that requests go to, or null for every ECU. The adapter keeps this until it restarts.
    private var target: String? = null

    suspend fun reset() = send(AdapterCommands.reset)

    suspend fun <T> execute(command: ReadCommand<T>, waiting: ReplyDeadline? = null) =
        send(command, waiting)

    // Only an acknowledged clear covers faults observed before this command.
    private suspend fun <T> send(command: Command<T>, waiting: ReplyDeadline? = null): ExchangeResult<T> {
        val before = link.canFaults
        val result = link.execute(command, waiting)
        if (result.restarted || command === AdapterCommands.reset) invalidate()
        if (command === AdapterCommands.forgetFaults) {
            forgot = true
            if (result is ExchangeResult.Replied && result.exchange.reply.ok) clearedFaults = before
        }
        if (result.stopped) delay(Timing.SETTLE)
        return result
    }

    private fun invalidate() {
        settled.clear()
        retried.clear()
        search = null
        target = null
        firmware = null
    }

    // A fault from before this connection is unknown, and it hides CAN cars from the search. Tried once.
    suspend fun forgetUnseenFaults(): ExchangeResult<Boolean>? =
        if (forgot) null else send(AdapterCommands.forgetFaults)

    // Null when requests now go to this ECU, or to every ECU.
    suspend fun address(ecu: String?): ExchangeResult.Failure? {
        val before = target
        if (ecu == before) return null
        val command = if (ecu != null) AdapterCommands.askOnly(ecu) else AdapterCommands.askEveryone(checkNotNull(before))
        if (settled[command.wire] == false) return ExchangeResult.Impossible
        repeat(2) {
            val result = send(command)
            if (result.restarted) return ExchangeResult.Restarted
            if (result !is ExchangeResult.Replied) return result as ExchangeResult.Failure
            if (result.exchange.value) {
                target = ecu
                return null
            }
        }
        if (ecu != null) {
            settled[command.wire] = false
            return ExchangeResult.Impossible
        }
        // Standard requests would still go to one ECU. Only a restart gets out of that.
        val result = reset()
        if (result is ExchangeResult.Failure) return result
        if (result.restarted) return ExchangeResult.Restarted
        link.close(LinkLoss.Unstable)
        return ExchangeResult.LinkLost(LinkLoss.Unstable, "Could not restore the broadcast address")
    }

    suspend fun prepare(hint: Protocol? = null): Setup {
        var restarts = 0
        var newSearch = false
        while (true) {
            val refused = settled[AdapterCommands.headersOn.wire] == false
            val command = if (refused) null else missing(hint)
            val result = if (command != null) send(command) else link.checkPending()
            when {
                result == null -> return if (refused) Setup.Lost(ExchangeResult.LinkLost(
                    LinkLoss.NoHeaders, "The adapter does not show headers")) else Setup.Ready(newSearch)
                result.restarted -> {
                    if (command == null) invalidate()
                    if (++restarts > RESTARTS) return Setup.Lost(ExchangeResult.LinkLost(
                        LinkLoss.Unstable, "The adapter keeps restarting"))
                    delay(Timing.SETTLE)
                }
                result is ExchangeResult.Failure -> return Setup.Lost(result)
                result is ExchangeResult.Replied -> if (settle(result.exchange)) newSearch = true
            }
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
    private fun settle(exchange: Exchange<*>): Boolean {
        val command = exchange.command
        val value = exchange.value
        val accepted = value is Firmware || value == true
        if (!accepted && retried.add(command.wire)) return false
        settled[command.wire] = accepted
        if (value is Firmware) firmware = value
        if (command in basics || command === AdapterCommands.forgetFaults) return false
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

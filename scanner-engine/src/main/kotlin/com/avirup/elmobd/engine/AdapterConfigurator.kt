package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.Protocol
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

sealed interface Setup {
    // With a new search, the next car request looks for the protocol and needs the long time limit.
    data class Ready(val newSearch: Boolean) : Setup
    // Without headers nobody can tell which ECU answered.
    data object HeadersRefused : Setup
    // Usually bad power.
    data object KeepsRestarting : Setup
    class Lost(val result: ExchangeResult<*>) : Setup
}

// Prepares the adapter and remembers what it has been told. Each connection gets its own, so a new
// connection sends everything again. Only the queue's worker may call it.
class AdapterConfigurator(private val link: CommandExecutor, canBlocked: Boolean = false) {
    // This fault outlives the connection, so the next configurator must be told about it.
    var canBlocked = canBlocked
        private set
    var firmware: Firmware? = null
        private set

    // Whether each command was accepted. A refused one is asked for once more, then never again.
    private val settled = mutableMapOf<String, Boolean>()
    private val retried = mutableSetOf<String>()
    private var search: String? = null

    // Every command goes through here, so no restart is missed.
    suspend fun <T> execute(command: Command<T>): ExchangeResult<T> {
        val result = link.execute(command)
        val reply = (result as? ExchangeResult.Replied)?.exchange?.reply
        if (reply?.canBlocked == true || (result as? ExchangeResult.Restarted)?.canBlocked == true) canBlocked = true
        if (result.restarted || command === AdapterCommands.reset) {
            settled.clear()
            retried.clear()
            search = null
        }
        return result
    }

    // Sends only what is missing. The hint is the protocol to try first.
    suspend fun prepare(hint: Protocol? = null): Setup {
        var restarts = 0
        var newSearch = false
        while (true) {
            if (settled[AdapterCommands.headersOn.wire] == false) return Setup.HeadersRefused
            val command = missing(hint) ?: return Setup.Ready(newSearch)
            val result = execute(command)
            if (result.restarted) {
                if (++restarts > RESTARTS) return Setup.KeepsRestarting
            } else if (result !is ExchangeResult.Replied) {
                return Setup.Lost(result)
            } else if (settle(command, result.exchange.value)) {
                if (command.wire == search) newSearch = true
                continue
            }
            // An adapter that was still busy takes the rest of the command for another one and answers that too.
            // The second prompt must arrive before the next command, or every later reply would be one behind.
            delay(SETTLE)
        }
    }

    private fun missing(hint: Protocol?): Command<*>? =
        basics.firstOrNull { it.wire !in settled }
            ?: AdapterCommands.forgetFaults.takeIf { canBlocked }
            ?: protocol(hint).takeIf { it.wire != search }

    // With its memory on, an adapter would save the hint for good.
    private fun protocol(hint: Protocol?): Command<Boolean> {
        val hinted = hint?.let { AdapterCommands.protocolHint(it.code) }
        val usable = settled[AdapterCommands.memoryOff.wire] == true && settled[hinted?.wire] != false
        return if (hinted != null && usable) hinted else AdapterCommands.automaticProtocol
    }

    // False when the command should be tried again.
    private fun settle(command: Command<*>, value: Any?): Boolean {
        val accepted = value is Firmware || value == true
        if (!accepted && retried.add(command.wire)) return false
        settled[command.wire] = accepted
        if (value is Firmware) firmware = value
        when {
            // Refused by adapters that do not know this fault, so asking again cannot help.
            command === AdapterCommands.forgetFaults -> canBlocked = false
            command in basics -> Unit
            // An adapter that refuses the automatic search still searches by itself.
            accepted || command === AdapterCommands.automaticProtocol -> search = command.wire
        }
        return true
    }

    private val ExchangeResult<*>.restarted
        get() = this is ExchangeResult.Restarted || (this is ExchangeResult.Replied && exchange.reply.restarted)

    private companion object {
        const val RESTARTS = 3
        val SETTLE = 500.milliseconds
        // Echo first, so later replies are clean. Headers show which ECU answered.
        val basics = listOf(AdapterCommands.echoOff, AdapterCommands.identify, AdapterCommands.lineFeedsOff,
            AdapterCommands.spacesOff, AdapterCommands.headersOn, AdapterCommands.memoryOff)
    }
}

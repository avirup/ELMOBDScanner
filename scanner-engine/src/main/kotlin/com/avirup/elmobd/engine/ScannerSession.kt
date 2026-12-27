package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.ObdDecoder
import com.avirup.elmobd.core.Protocol
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Separate from the adapter's connection, so a silent car can be asked again without a new one.
sealed interface CarState {
    data object Searching : CarState
    // Usually the ignition is off.
    data class Silent(val error: AdapterError?) : CarState
    // It answers on a protocol that the app cannot read. Null when the adapter does not say which.
    data class Unreadable(val code: Char?) : CarState
    data class Answering(val protocol: Protocol) : CarState
}

// Runs one open connection. The link must have been started. The hint is the protocol to try first.
class ScannerSession(private val link: CommandExecutor, private val time: TimeSource,
                     private val hint: Protocol? = null, canBlocked: Boolean = false) {
    private val adapter = AdapterConfigurator(link, canBlocked)
    private val queue = RequestQueue()
    private val state = MutableStateFlow<CarState>(CarState.Searching)

    // Only the queue's worker uses these.
    private var protocol: Protocol? = null
    private var found: ExchangeResult<ElmReply>? = null
    private var quietUntil: TimeMark? = null

    val car: StateFlow<CarState> = state.asStateFlow()
    val firmware get() = adapter.firmware
    val canBlocked get() = adapter.canBlocked

    suspend fun <T> ask(command: Command<T>, lane: Lane): ExchangeResult<T> = queue.ask(command, lane)

    // Searches again if the car was silent. Otherwise it returns the first reply of the known car.
    suspend fun findCar(): ExchangeResult<ElmReply> = ask(ObdCommands.firstSupportPage, Lane.Discovery)

    // Looks for the car, then serves requests until the link is lost.
    suspend fun run(): LinkLoss = coroutineScope {
        launch(start = CoroutineStart.UNDISPATCHED) { findCar() }
        queue.serve(link.lost, ::handle)
    }

    private suspend fun handle(command: Command<*>): ExchangeResult<*> {
        prepare()?.let { return it }
        if (command.widths.isEmpty()) return adapter.execute(command)
        if (command === ObdCommands.firstSupportPage) return found ?: search()
        if (protocol == null) {
            // A silent car is not searched again for every reading, because each search takes long.
            if (state.value != CarState.Searching) return ExchangeResult.NoCar
            val result = search()
            if (protocol == null) return if (link.lost.isCompleted) result else ExchangeResult.NoCar
        }
        val result = askCar(command)
        if (protocol == null && state.value is CarState.Answering) state.value = CarState.Silent(result.error)
        return result
    }

    // Null when the adapter is ready. After a restart the car must be found again.
    private suspend fun prepare(): ExchangeResult<Nothing>? = when (val setup = adapter.prepare(hint)) {
        is Setup.Ready -> {
            if (setup.newSearch) {
                protocol = null
                found = null
                state.value = CarState.Searching
            }
            null
        }
        Setup.HeadersRefused -> close(LinkLoss.NoHeaders, "The adapter does not show headers")
        Setup.KeepsRestarting -> close(LinkLoss.Unstable, "The adapter keeps restarting")
        is Setup.Lost -> setup.result
    }

    private suspend fun search(): ExchangeResult<ElmReply> {
        protocol = null
        state.value = CarState.Searching
        var result: ExchangeResult<ElmReply> = ExchangeResult.NoCar
        for (attempt in 1..SEARCHES) {
            prepare()?.let { return it }
            result = askCar(ObdCommands.firstSupportPage)
            if (protocol != null) return result.also { found = it }
            if (state.value is CarState.Unreadable || link.lost.isCompleted) return result
            // After a restart, prepare sends everything again, with ATFE if a fault was seen.
            if (!result.restarted && !adapter.forgetUnseenFaults()) break
        }
        state.value = CarState.Silent(result.error)
        return result
    }

    // Decoded before anything else is sent, so nothing follows a reply that does not match.
    // "protocol" is null afterwards if there is no readable car.
    private suspend fun <T> askCar(command: Command<T>): ExchangeResult<T> {
        quietUntil?.let { until ->
            withTimeoutOrNull(-until.elapsedNow()) { link.lost.await() }
            quietUntil = null
        }
        val result = adapter.execute(command)
        val exchange = (result as? ExchangeResult.Replied)?.exchange ?: return result
        val reply = exchange.reply
        if (reply.restarted) return result
        val heard = reply.lines.isNotEmpty() && (reply.error == null || reply.error == AdapterError.DataError)
        if (reply.error in gone) protocol = null
        // The adapter may have searched again by itself, and found another protocol.
        if (heard && (protocol == null || reply.searched)) identify()?.let { return it }
        val known = protocol ?: return result.also { found = null }
        val answers = ObdDecoder.readings(known.decode(reply.lines), command.widths)
        if (answers.any { it is EcuAnswer.Mismatch }) return close(LinkLoss.Mismatch, "The reply does not match the request")
        // The answer can still come, and would then look like the answer to the next request.
        if (answers.any { it is EcuAnswer.Waiting }) quietUntil = time.markNow() + Timing.MORE_TIME
        return ExchangeResult.Replied(exchange.with(CarReply(known, answers)))
    }

    // Asks which protocol the adapter found. Null when it said something.
    private suspend fun identify(): ExchangeResult<Nothing>? {
        val result = adapter.execute(AdapterCommands.protocol)
        result.failure?.let { return it }
        val exchange = (result as ExchangeResult.Replied).exchange
        if (exchange.reply.restarted) return ExchangeResult.Restarted(exchange.reply.canBlocked)
        val now = Protocol.entries.find { it.code == exchange.value }
        if (now != protocol) found = null
        protocol = now
        state.value = if (now == null) CarState.Unreadable(exchange.value) else CarState.Answering(now)
        return null
    }

    private fun close(reason: LinkLoss, detail: String): ExchangeResult.LinkLost {
        link.close(reason)
        return ExchangeResult.LinkLost(reason, detail)
    }

    private val ExchangeResult<*>.error get() = (this as? ExchangeResult.Replied)?.exchange?.reply?.error

    private companion object {
        const val SEARCHES = 2
        // The adapter gave up the protocol, so the car must be searched again.
        val gone = setOf(AdapterError.UnableToConnect, AdapterError.BusInit)
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.ObdDecoder
import com.avirup.elmobd.core.Protocol
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
// "reset" restarts the adapter before anything else.
class ScannerSession(private val link: CommandExecutor, private val hint: Protocol? = null,
                     canBlocked: Boolean = false, private val reset: Boolean = false) {
    private val adapter = AdapterConfigurator(link, canBlocked)
    private val queue = RequestQueue(firstRead = ObdCommands.firstSupportPage)
    private val state = MutableStateFlow<CarState>(CarState.Searching)
    private val prepared = MutableStateFlow(false)

    // Only the queue's worker uses these.
    private var protocol: Protocol? = null
    private var found: ExchangeResult<ElmReply>? = null
    private var exhausted = false

    val car: StateFlow<CarState> = state.asStateFlow()
    // True once the adapter has accepted its settings. A later restart does not change it.
    val ready: StateFlow<Boolean> = prepared.asStateFlow()
    internal var readyAt: Duration? = null
        private set
    val firmware get() = adapter.firmware
    val canBlocked get() = adapter.canBlocked

    suspend fun <T> ask(command: Command<T>, lane: Lane): ExchangeResult<T> {
        // Reject invalid requests in the caller, before they can terminate the worker.
        adapter.validate(command)
        return queue.ask(command, lane)
    }

    // Searches again if the car was silent. Otherwise it returns the first reply of the known car.
    suspend fun findCar(): ExchangeResult<ElmReply> = ask(ObdCommands.firstSupportPage, Lane.Discovery)

    // Looks for the car, then serves requests until the link is lost.
    suspend fun run(): LinkLoss = coroutineScope {
        launch(start = CoroutineStart.UNDISPATCHED) {
            // A busy adapter only stops its work at the first try.
            if (reset && ask(AdapterCommands.reset, Lane.Discovery).stopped) ask(AdapterCommands.reset, Lane.Discovery)
            findCar()
        }
        queue.serve(link.lost, ::handle)
    }

    private suspend fun handle(command: Command<*>): ExchangeResult<*> = try {
        dispatch(command)
    } catch (failure: LinkFailure) {
        close(failure.reason, failure.message)
    }

    private suspend fun dispatch(command: Command<*>): ExchangeResult<*> {
        // A reset must also reach an adapter that cannot be prepared.
        if (command !== AdapterCommands.reset) prepare()?.let { return it }
        if (command.widths.isEmpty()) return adapter.execute(command).also {
            if (it.restarted || command === AdapterCommands.reset) resetSearch()
        }
        if (command === ObdCommands.firstSupportPage) return found ?: search()
        if (protocol == null) {
            // A silent car is not searched again for every reading, because each search takes long.
            if (state.value != CarState.Searching) return ExchangeResult.NoCar
            val result = search()
            if (protocol == null) return result.failure ?: ExchangeResult.NoCar
        }
        val result = askCar(command)
        if (protocol == null && state.value is CarState.Answering) state.value = CarState.Silent(result.error)
        return result
    }

    private fun resetSearch() {
        protocol = null
        found = null
        exhausted = false
        state.value = CarState.Searching
    }

    // Null when the adapter is ready. After a restart the car must be found again.
    private suspend fun prepare(): ExchangeResult<Nothing>? = when (val setup = adapter.prepare(hint)) {
        is Setup.Ready -> {
            if (setup.newSearch) {
                if (!exhausted) resetSearch()
                exhausted = false
            }
            if (readyAt == null) {
                readyAt = link.elapsed
                prepared.value = true
            }
            null
        }
        Setup.HeadersRefused -> close(LinkLoss.NoHeaders, "The adapter does not show headers")
        Setup.KeepsRestarting -> close(LinkLoss.Unstable, "The adapter keeps restarting")
        is Setup.Lost -> setup.result
    }

    private suspend fun search(): ExchangeResult<ElmReply> {
        resetSearch()
        var result = askCar(ObdCommands.firstSupportPage)
        if (protocol == null && state.value == CarState.Searching && !link.lost.isCompleted) {
            val clear = if (result.restarted) null else adapter.forgetUnseenFaults()
            if (clear != null && !clear.restarted) clear.failure?.let { return it }
            if (result.restarted || clear?.restarted == true || (clear is ExchangeResult.Replied && clear.exchange.value)) {
                prepare()?.let { return it }
                result = askCar(ObdCommands.firstSupportPage)
            }
        }
        if (result is ExchangeResult.Replied && protocol != null) found = result
        else if (state.value == CarState.Searching && !link.lost.isCompleted) {
            // Reapplying settings after the final restart must not start another pair of searches.
            exhausted = result.restarted
            state.value = CarState.Silent(result.error)
        }
        return result
    }

    // Decoded before anything else is sent, so nothing follows a reply that does not match.
    // "protocol" is null afterwards if there is no readable car.
    private suspend fun <T> askCar(command: Command<T>): ExchangeResult<T> {
        val result = adapter.execute(command)
        if (result.restarted) return result.also { resetSearch() }
        if (result !is ExchangeResult.Replied) return result
        val exchange = result.exchange
        val reply = exchange.reply
        val heard = reply.lines.isNotEmpty() && (reply.error == null || reply.error == AdapterError.DataError)
        if (reply.error in gone) protocol = null
        // The adapter may have searched again by itself, and found another protocol.
        if (heard && (protocol == null || reply.searched)) identify()?.let {
            if (it.restarted) resetSearch()
            return it
        }
        val known = protocol ?: return result.also { found = null }
        val decoded = decode(known, command, reply)
        if (decoded.waiting) link.expectLateReply(exchange.received) { decode(known, command, it).waiting }
        state.value = CarState.Answering(known)
        return ExchangeResult.Replied(exchange.with(decoded))
    }

    private fun decode(known: Protocol, command: Command<*>, reply: ElmReply): CarReply {
        val answers = ObdDecoder.readings(known.decode(reply.lines), command.widths)
        if (answers.any { it is EcuAnswer.Mismatch })
            throw LinkFailure(LinkLoss.Mismatch, "The reply does not match the request")
        return CarReply(known, answers)
    }

    // Asks which protocol the adapter found. Null when it said something.
    private suspend fun identify(): ExchangeResult<Nothing>? {
        val result = adapter.execute(AdapterCommands.protocol)
        result.failure?.let { return it }
        val exchange = (result as ExchangeResult.Replied).exchange
        if (exchange.reply.restarted) return ExchangeResult.Restarted(exchange.reply.canBlocked)
        val now = exchange.value?.let { Protocol.of(it) }
        if (now != protocol) found = null
        protocol = now
        if (now == null) state.value = CarState.Unreadable(exchange.value)
        return null
    }

    private fun close(reason: LinkLoss, detail: String): ExchangeResult.LinkLost {
        link.close(reason)
        return ExchangeResult.LinkLost(reason, detail)
    }

    private val CarReply.waiting get() = answers.any { it is EcuAnswer.Waiting }
    private val ExchangeResult<*>.error get() = (this as? ExchangeResult.Replied)?.exchange?.reply?.error

    private companion object {
        // The adapter gave up the protocol, so the car must be searched again.
        val gone = setOf(AdapterError.UnableToConnect, AdapterError.BusInit)
    }
}

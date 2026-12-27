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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
class ScannerSession internal constructor(
    private val link: CommandExecutor, private val hint: Protocol? = null,
    canBlocked: Boolean = false, private val reset: Boolean = false,
    private val publish: (ScannerState.Connected) -> Unit = {}
) {
    private val adapter = AdapterConfigurator(link, canBlocked)
    private val queue = RequestQueue()
    private val startup = CompletableDeferred<ExchangeResult<ElmReply>>()
    private val state = MutableStateFlow<CarState>(CarState.Searching)
    private val protocol get() = (state.value as? CarState.Answering)?.protocol
    private var found: ExchangeResult.Replied<ElmReply>? = null

    // Screens read both of these from ScannerState.Connected.
    internal val car: StateFlow<CarState> = state.asStateFlow()
    internal var readyAt: Duration? = null
        private set
    internal var lastProtocol: Protocol? = null
        private set
    internal val firmware get() = adapter.firmware
    internal val canBlocked get() = adapter.canBlocked

    suspend fun <T> ask(command: Command<T>, lane: Lane): ExchangeResult<T> {
        if (command === ObdCommands.firstSupportPage && !startup.isCompleted)
            return startup.await().forCommand(command)
        return queue.ask(command, lane)
    }

    suspend fun findCar(): ExchangeResult<ElmReply> = ask(ObdCommands.firstSupportPage, Lane.Discovery)

    internal suspend fun run(): LinkLoss = try {
        queue.serve(link.lost, startup = {
            startup.complete(guard {
                if (reset) {
                    val first = adapter.execute(AdapterCommands.reset)
                    val result = if (first.stopped) adapter.execute(AdapterCommands.reset) else first
                    if (result is ExchangeResult.Failure && !result.restarted) return@guard result
                }
                prepare() ?: search()
            })
        }) { command -> guard { dispatch(command) } }
    } finally {
        if (!startup.isCompleted) {
            val reason = if (currentCoroutineContext().isActive && link.lost.isCompleted) link.lost.await() else LinkLoss.ClosedByApp
            startup.complete(ExchangeResult.LinkLost(reason, "Startup ended"))
        }
    }

    private suspend fun <T> guard(block: suspend () -> ExchangeResult<T>): ExchangeResult<T> = try {
        block()
    } catch (failure: LinkFailure) {
        link.close(failure.reason)
        ExchangeResult.LinkLost(failure.reason, failure.message)
    }

    private fun update(car: CarState) {
        state.value = car
        if (readyAt != null && !link.lost.isCompleted) publish(ScannerState.Connected(firmware, car, this))
    }

    private suspend fun dispatch(command: Command<*>): ExchangeResult<*> {
        prepare()?.let { return it }
        if (command.widths.isEmpty()) return adapter.execute(command).also {
            if (it.restarted) resetSearch()
        }
        if (command === ObdCommands.firstSupportPage) return found ?: search()
        if (protocol == null) {
            if (state.value != CarState.Searching) return ExchangeResult.NoCar
            val result = search()
            if (result is ExchangeResult.Failure) return result
            val first = found?.exchange ?: return ExchangeResult.NoCar
            if (command === ObdCommands.supportPage(0) && first.car?.answers?.any { it is EcuAnswer.Data } == true) {
                // The search just obtained this page for the queued request.
                return ExchangeResult.Replied(Exchange(command, first.raw, first.reply, first.sent,
                    first.received, first.interrupted, first.car))
            }
        }
        return askCar(command)
    }

    private fun resetSearch() {
        found = null
        update(CarState.Searching)
    }

    private suspend fun prepare(): ExchangeResult.Failure? = when (val setup = adapter.prepare(hint)) {
        is Setup.Ready -> {
            if (readyAt == null) readyAt = link.elapsed
            if (setup.newSearch) {
                found = null
                // After a failed search, only findCar may start another one.
                update(if (state.value is CarState.Silent) state.value else CarState.Searching)
            }
            null
        }
        is Setup.Lost -> setup.result.also { if (it is ExchangeResult.LinkLost) link.close(it.reason) }
    }

    private suspend fun search(): ExchangeResult<ElmReply> {
        resetSearch()
        var result = askCar(ObdCommands.firstSupportPage)
        if (state.value == CarState.Searching && !link.lost.isCompleted) {
            val clear = if (result.restarted) null else adapter.forgetUnseenFaults()
            if (clear is ExchangeResult.Failure && !clear.restarted) return clear
            if (result.restarted || clear?.restarted == true || (clear is ExchangeResult.Replied && clear.exchange.value)) {
                prepare()?.let { return it }
                result = askCar(ObdCommands.firstSupportPage)
            }
        }
        if (result is ExchangeResult.Replied && protocol != null) found = result
        else if (state.value == CarState.Searching && !link.lost.isCompleted) update(CarState.Silent(result.error))
        return result
    }

    private suspend fun <T> askCar(command: Command<T>): ExchangeResult<T> {
        val before = protocol
        val result = adapter.execute(command) {
            // Until ATDPN answers, only the text can say that more is coming.
            if (before == null || it.searched) it.mayBePending else decode(before, command, it).waiting
        }
        if (result.restarted) return result.also { resetSearch() }
        if (result !is ExchangeResult.Replied) return result
        val exchange = result.exchange
        val reply = exchange.reply
        if (reply.error in gone) {
            found = null
            if (before != null) update(CarState.Silent(reply.error))
            return result
        }
        var bus = before
        if ((before == null || reply.searched) && reply.mayBeFromCar) {
            val id = identify(before)
            if (id !is ExchangeResult.Replied) return id as ExchangeResult.Failure
            bus = id.exchange.value?.let { Protocol.of(it) }
        }
        return if (bus == null) result else ExchangeResult.Replied(exchange.with(heard(bus, before, command, reply)))
    }

    // Asks which protocol the adapter found. Nothing is guessed when it does not say.
    private suspend fun identify(before: Protocol?): ExchangeResult<Char?> {
        val id = adapter.execute(AdapterCommands.protocol)
        if (id.restarted) {
            resetSearch()
            return ExchangeResult.Restarted
        }
        if (id is ExchangeResult.Replied) {
            val now = id.exchange.value?.let { Protocol.of(it) }
            if (now != before) found = null
            if (now == null) update(CarState.Unreadable(id.exchange.value))
        }
        return id
    }

    // Only a decoded ECU message proves that a car answers.
    private fun heard(bus: Protocol, before: Protocol?, command: Command<*>, reply: ElmReply): CarReply {
        val decoded = decode(bus, command, reply)
        if (decoded.answers.isNotEmpty()) {
            lastProtocol = bus
            update(CarState.Answering(bus))
        } else if (before != null && bus != before) {
            resetSearch()
        }
        return decoded
    }

    private fun decode(known: Protocol, command: Command<*>, reply: ElmReply): CarReply {
        val answers = ObdDecoder.readings(known.decode(reply.lines), command.widths)
        if (answers.any { it is EcuAnswer.Mismatch })
            throw LinkFailure(LinkLoss.Mismatch, "The reply does not match the request")
        return CarReply(known, answers)
    }

    private val ElmReply.mayBeFromCar
        get() = lines.isNotEmpty() && !ok && (error == null || error == AdapterError.DataError)
    private val CarReply.waiting get() = answers.any { it is EcuAnswer.Waiting }
    private val ExchangeResult<*>.error get() = (this as? ExchangeResult.Replied)?.exchange?.reply?.error

    private companion object {
        // The adapter gave up the protocol, so the car must be searched again.
        val gone = setOf(AdapterError.UnableToConnect, AdapterError.BusInit)
    }
}

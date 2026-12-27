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

    val car: StateFlow<CarState> = state.asStateFlow()
    internal var readyAt: Duration? = null
        private set
    internal var lastProtocol: Protocol? = null
        private set
    val firmware get() = adapter.firmware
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
        val result = adapter.execute(command)
        if (result.restarted) return result.also { resetSearch() }
        if (result !is ExchangeResult.Replied) return result
        val exchange = result.exchange
        val reply = exchange.reply
        if (reply.error in gone) {
            found = null
            if (protocol != null) update(CarState.Silent(reply.error))
            return result
        }
        val previous = protocol
        var known = previous
        var late: MutableList<ElmReply>? = null
        if ((previous == null || reply.searched) && reply.lines.isNotEmpty() && !reply.ok &&
            (reply.error == null || reply.error == AdapterError.DataError)) {
            // Until ATDPN answers, use a possible pending marker only to defer writes, never to infer framing.
            if (reply.mayBePending) {
                val buffered = mutableListOf<ElmReply>()
                late = buffered
                link.expectLateReply(exchange.received) {
                    buffered += it
                    it.mayBePending
                }
            }
            val id = adapter.execute(AdapterCommands.protocol)
            if (id.restarted) {
                resetSearch()
                return ExchangeResult.Restarted
            }
            if (id is ExchangeResult.Failure) return id
            val code = (id as ExchangeResult.Replied).exchange.value
            known = code?.let { Protocol.of(it) }
            if (known != previous) found = null
            if (known == null) {
                update(CarState.Unreadable(code))
                return result
            }
        }
        val bus = known ?: return result
        val decoded = decode(bus, command, reply)
        late?.forEach { decode(bus, command, it) }
        if (decoded.waiting && late == null)
            link.expectLateReply(exchange.received) { decode(bus, command, it).waiting }
        if (decoded.answers.isNotEmpty()) {
            lastProtocol = bus
            update(CarState.Answering(bus))
        } else if (previous != null && bus != previous) {
            resetSearch()
        }
        return ExchangeResult.Replied(exchange.with(decoded))
    }

    private fun decode(known: Protocol, command: Command<*>, reply: ElmReply): CarReply {
        val answers = ObdDecoder.readings(known.decode(reply.lines), command.widths)
        if (answers.any { it is EcuAnswer.Mismatch })
            throw LinkFailure(LinkLoss.Mismatch, "The reply does not match the request")
        return CarReply(known, answers)
    }

    private val CarReply.waiting get() = answers.any { it is EcuAnswer.Waiting }
    private val ExchangeResult<*>.error get() = (this as? ExchangeResult.Replied)?.exchange?.reply?.error

    private companion object {
        // The adapter gave up the protocol, so the car must be searched again.
        val gone = setOf(AdapterError.UnableToConnect, AdapterError.BusInit)
    }
}

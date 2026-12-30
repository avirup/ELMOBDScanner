package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.VehicleScope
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
    // It answered before and then stopped, usually because the ignition was switched off. Readings are still
    // tried on this protocol, so the car comes back by itself.
    data class Quiet(val protocol: Protocol) : CarState
}

// The car at the end of one explicit connection. Automatic reconnects keep it (R19).
// "address" is that of the Bluetooth adapter.
internal class VehicleSlot(val scope: VehicleScope = VehicleScope(), val address: String? = null) {
    val recording = MutableStateFlow(false)
}

// Runs one open connection. The link must have been started. The hint is the protocol to try first.
// "reset" restarts the adapter before anything else.
internal class ScannerSession(
    private val link: CommandExecutor, private val hint: Protocol? = null,
    canBlocked: Boolean = false, private val reset: Boolean = false,
    internal val slot: VehicleSlot = VehicleSlot(),
    private val publish: (ScannerState.Connected) -> Unit = {}
) {
    internal val elapsed get() = link.elapsed
    internal val vehicle get() = slot.scope
    private val adapter = AdapterConfigurator(link, canBlocked)
    private val queue = RequestQueue()
    private val startup = CompletableDeferred<ExchangeResult<ElmReply>>()
    private val state = MutableStateFlow<CarState>(CarState.Searching)
    private val protocol get() = when (val now = state.value) {
        is CarState.Answering -> now.protocol
        is CarState.Quiet -> now.protocol
        else -> null
    }
    private val responders = mutableSetOf<String>()
    // Car requests in a row without any ECU.
    private var unheard = 0
    // The last finished search found no car.
    private var waiting = false
    // Discovery consumes each new search or silence probe once, including on the same protocol.
    class PageZero(val sequence: Long, val search: Long, val reply: ExchangeResult.Replied<ElmReply>)
    private var sequence = 0L
    private var searches = 0L
    private val latest = MutableStateFlow<PageZero?>(null)
    val pageZero = latest.asStateFlow()

    private fun remember(result: ExchangeResult<ElmReply>, fresh: Boolean) {
        val exchange = (result as? ExchangeResult.Replied)?.exchange ?: return
        val car = exchange.car ?: return
        if (state.value !is CarState.Answering || car.answers.none { it.confirmsCar }) return
        if (fresh) searches++
        latest.value = PageZero(++sequence, searches, result)
    }

    // The repository exposes car state without exposing the session.
    internal val car: StateFlow<CarState> = state.asStateFlow()
    internal var readyAt: Duration? = null
        private set
    internal var lastProtocol: Protocol? = null
        private set
    internal val firmware get() = adapter.firmware
    internal val canBlocked get() = adapter.canBlocked
    internal val lost get() = link.lost

    internal suspend fun <T> ask(command: ReadCommand<T>, lane: Lane): ExchangeResult<T> {
        if (command === ObdCommands.firstSupportPage && !startup.isCompleted)
            return startup.await().forCommand(command)
        return queue.ask(command, lane)
    }

    // For a diagnostic scan. See RequestQueue.exclusively.
    internal suspend fun <T> exclusively(block: suspend () -> T): T = queue.exclusively(block)

    suspend fun findCar(): ExchangeResult<ElmReply> = ask(ObdCommands.firstSupportPage, Lane.Discovery)

    internal suspend fun run(): LinkLoss = try {
        queue.serve(link.lost, startup = {
            startup.complete(guard {
                if (reset) {
                    val first = adapter.reset()
                    val result = if (first.stopped) adapter.reset() else first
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
        if (car !is CarState.Answering && car !is CarState.Quiet) responders.clear()
        if (car != CarState.Searching) waiting = car is CarState.Silent
        state.value = car
        if (readyAt != null && !link.lost.isCompleted) publish(ScannerState.Connected(firmware, car, this, waiting))
    }

    private suspend fun dispatch(command: ReadCommand<*>): ExchangeResult<*> {
        prepare()?.let { return it }
        if (!command.asksCar) return adapter.execute(command).also {
            if (it.restarted) resetSearch()
        }
        if (command === ObdCommands.firstSupportPage) {
            if (state.value is CarState.Quiet) return probe()
            return latest.value?.reply ?: search()
        }
        if (protocol == null) {
            if (state.value != CarState.Searching) return ExchangeResult.NoCar
            val result = search()
            if (result is ExchangeResult.Failure) return result
            val first = latest.value?.reply?.exchange ?: return ExchangeResult.NoCar
            if (command === ObdCommands.supportPage(0) && first.car?.answers?.any { it is EcuAnswer.Data } == true) {
                // The search just obtained this page for the queued request.
                return ExchangeResult.Replied(first.with(first.car, ObdCommands.supportPage(0)))
            }
        }
        return askCar(command).also { noticeSilence() }
    }

    private suspend fun probe(): ExchangeResult<ElmReply> {
        val result = askCar(ObdCommands.supportPage(0))
        if (result !is ExchangeResult.Replied) return result
        val exchange = result.exchange
        val probe = ExchangeResult.Replied(exchange.with(exchange.car, ObdCommands.firstSupportPage))
        remember(probe, fresh = false)
        return probe
    }

    // A single reading can be missing on a car that answers, so page 0 decides.
    private suspend fun noticeSilence() {
        if (unheard < UNHEARD || state.value !is CarState.Answering) return
        probe()
        val known = protocol ?: return
        if (unheard > 0 && !link.lost.isCompleted) update(CarState.Quiet(known))
    }

    private fun resetSearch() {
        latest.value = null
        update(CarState.Searching)
    }

    private suspend fun prepare(): ExchangeResult.Failure? = when (val setup = adapter.prepare(hint)) {
        is Setup.Ready -> {
            if (readyAt == null) readyAt = link.elapsed
            if (setup.newSearch) {
                latest.value = null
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
        remember(result, fresh = true)
        if (state.value == CarState.Searching && !link.lost.isCompleted) update(CarState.Silent(result.error))
        return result
    }

    private suspend fun <T> askCar(command: ReadCommand<T>): ExchangeResult<T> {
        val before = protocol
        val ecu = command.ecu
        // Recheck at dispatch. Setup or a queued search can change the bus after scheduling.
        if (command.widths.size > 1 && before?.isCan != true) return ExchangeResult.Impossible
        if (ecu != null && (before != command.protocol || ecu !in responders)) return ExchangeResult.Unavailable
        adapter.address(ecu)?.let {
            if (it.restarted) resetSearch()
            return it
        }
        val replies = ReadingReplies(before, command)
        val result = adapter.execute(command, replies::accept)
        if (result.restarted) return result.also { resetSearch() }
        if (result !is ExchangeResult.Replied) return result
        val exchange = result.exchange
        val reply = exchange.reply
        if (reply.error in gone) {
            latest.value = null
            if (before != null) update(CarState.Silent(reply.error))
            return result
        }
        var bus = before
        if ((before == null || reply.searched) && reply.mayBeFromCar) {
            bus = identify(before) { return it }
        }
        if (bus == null) return result
        if (bus != before) {
            responders.clear()
            if (ecu != null) {
                resetSearch()
                return ExchangeResult.Unavailable
            }
        }
        val decoded = replies.finish(bus)
        val heard = decoded.answers.any { it.confirmsCar }
        if (heard) unheard = 0 else if (!command.isIdentity) unheard++
        if (heard) {
            for (answer in decoded.answers) if (answer.confirmsCar) responders.add(answer.ecu)
            lastProtocol = bus
            update(CarState.Answering(bus))
        } else if (before != null && bus != before) {
            resetSearch()
        }
        return ExchangeResult.Replied(exchange.with(decoded))
    }

    // Asks which protocol the adapter found. Nothing is guessed when it does not say.
    private suspend inline fun identify(before: Protocol?, failed: (ExchangeResult.Failure) -> Nothing): Protocol? {
        val id = adapter.execute(AdapterCommands.protocol)
        if (id.restarted) {
            resetSearch()
            failed(ExchangeResult.Restarted)
        }
        if (id !is ExchangeResult.Replied) failed(id as ExchangeResult.Failure)
        val code = id.exchange.value
        val now = code?.let { Protocol.of(it) }
        if (now != before) latest.value = null
        if (now == null) update(CarState.Unreadable(code))
        return now
    }

    private val ElmReply.mayBeFromCar
        get() = lines.isNotEmpty() && !ok && (error == null || error == AdapterError.DataError)
    private val ExchangeResult<*>.error get() = (this as? ExchangeResult.Replied)?.exchange?.reply?.error

    private companion object {
        const val UNHEARD = 3
        // The adapter gave up the protocol, so the car must be searched again.
        val gone = setOf(AdapterError.UnableToConnect, AdapterError.BusInit)
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.SavedFacts
import com.avirup.elmobd.core.VehicleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// The wall clock is only for display. The session owns the cached search reply.
// "known" is what earlier connections to this car found. "identified" runs after each reply about the car's identity,
// so that a saved car can spare the next page.
internal class DiscoveryEngine(private val session: ScannerSession, known: DiscoveryResult = DiscoveryResult(session.vehicle),
                      private val vinFirst: () -> Boolean = { false }, private val identified: () -> Unit = {},
                      private val now: () -> Long = System::currentTimeMillis) {
    init { require(known.vehicle === session.vehicle) { "Discovery belongs to another vehicle" } }

    private val found = MutableStateFlow(known)
    private val running = Mutex()
    private var sequence = 0L
    @Volatile var completedSearch = 0L
        private set
    private var searchNumber = 0L

    val result: StateFlow<DiscoveryResult> = found.asStateFlow()

    // Counts for the whole connection. Another bus has other ECUs, so it starts again.
    private val identityAsked = mutableMapOf<ReadCommand<*>, Int>()
    private var identityBus: Protocol? = null

    // An active pass can already have picked up the new scope. Give missing pages one budget.
    private var checked = known.vehicle
    suspend fun fillAfterMove() {
        val missing = running.withLock { checked !== found.value.vehicle && found.value.unresolved.isNotEmpty() }
        if (missing) run()
    }

    // The car is another one than before the reconnect. What this connection said stays.
    fun startOver(): Boolean {
        val pending = found.value.unresolved
        val other = VehicleScope()
        session.slot.scope = other
        val moved = found.updateAndGet { it.movedTo(other) }
        // A page already missing before the move has had its attempts on this connection.
        return moved.unresolved.any { it !in pending }
    }

    // The car was recognised.
    fun join(saved: SavedFacts) { found.update { it.joined(saved.restored(it.vehicle)) } }

    // Concurrent callers join the active pass. A later pass retries only missing pages.
    suspend fun run() {
        if (!running.tryLock()) return running.withLock { }
        try {
            val asked = mutableMapOf<Int, Int>()
            val initial = session.car.value.let { it !is CarState.Answering && it !is CarState.Quiet }
            if (initial && !search(asked)) return
            withTimeoutOrNull(Timing.DISCOVERY) {
                if (!initial && !search(asked)) return@withTimeoutOrNull
                while (true) {
                    acceptLatest(asked)
                    val snapshot = found.value
                    checked = snapshot.vehicle
                    val identity = nextIdentity()
                    val early = identity === ObdCommands.vin && vinFirst() && identityAsked.isEmpty()
                    val page = if (early) null else snapshot.unresolved.firstOrNull { asked.getOrDefault(it, 0) < TRIES }
                    val command = if (page != null) ObdCommands.supportPage(page) else identity ?: break
                    if (page != null) asked.merge(page, 1, Int::plus) else identityAsked.merge(command, 1, Int::plus)
                    val reply = session.ask(command, Lane.Discovery)
                    if (reply.restarted) {
                        // Re-evaluate page zero before deciding which pages still exist.
                        if (!search(asked)) break
                        continue
                    }
                    val car = (reply as? ExchangeResult.Replied)?.exchange?.car ?: break
                    if (page != null) add(page, car)
                    else {
                        found.update { it.with(command, car.answers, now(), session.firmware, session.slot.adapter) }
                        identified()
                    }
                }
            }
            // A lost link or a silent car leaves the question open.
            if (session.car.value is CarState.Answering && !session.lost.isCompleted) {
                completedSearch = searchNumber
                found.update { it.identified() }
            }
        } finally {
            running.unlock()
        }
    }

    private fun nextIdentity(): ReadCommand<*>? {
        val bus = (found.value.protocol as? Evidence.Known)?.value
        if (bus != identityBus) identityAsked.clear()
        identityBus = bus
        // The calibration comes first, unless a saved car can be recognised. Turns let both be asked before either is repeated.
        val order = listOf(ObdCommands.calibration, ObdCommands.vin)
        return (if (vinFirst()) order.asReversed() else order)
            .filter { found.value.identity.lacks(it) && identityAsked.getOrDefault(it, 0) < TRIES }
            .minByOrNull { identityAsked.getOrDefault(it, 0) }
    }

    private suspend fun search(asked: MutableMap<Int, Int>): Boolean {
        // A live reply can establish a new bus even if the following page-zero search fails.
        val bus = (session.car.value as? CarState.Answering)?.protocol
        val previous = found.value.protocol
        if (bus != null && previous is Evidence.Known && previous.value != bus) {
            found.update { DiscoveryResult(it.vehicle) }
        }
        if (bus == null || session.pageZero.value == null) session.findCar()
        acceptLatest(asked)
        return session.car.value is CarState.Answering && session.pageZero.value != null
    }

    private fun acceptLatest(asked: MutableMap<Int, Int>) {
        val page = session.pageZero.value ?: return
        if (page.sequence == sequence) return
        if (page.search != searchNumber && searchNumber != 0L) {
            if (session.slot.recording.value) identityAsked.clear()
            found.update { it.reopened() }
        }
        sequence = page.sequence
        searchNumber = page.search
        asked.merge(0, 1, Int::plus)
        add(0, checkNotNull(page.reply.exchange.car))
    }

    private fun add(page: Int, car: CarReply) {
        found.update { it.with(car.protocol, page, car.answers, now(), session.firmware, session.slot.adapter) }
    }

    private companion object {
        const val TRIES = 2
    }
}

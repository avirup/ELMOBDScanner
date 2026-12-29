package com.avirup.elmobd.engine

import com.avirup.elmobd.core.IdentityRequests
import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.SavedFacts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// The wall clock is only for display. The session owns the cached search reply.
// "known" is what earlier connections to this car found. "identified" runs after each reply about the car's identity,
// so that a saved car can spare the next page.
internal class DiscoveryEngine(private val session: ScannerSession, known: DiscoveryResult = DiscoveryResult(session.vehicle),
                      private val retry: () -> IdentityRequests = { IdentityRequests() }, private val identified: () -> Unit = {},
                      private val chosenEcu: (DiscoveryResult) -> String? = { null },
                      private val now: () -> Long = System::currentTimeMillis) {
    init { require(known.vehicle === session.vehicle) { "Discovery belongs to another vehicle" } }

    private val found = MutableStateFlow(known)
    private val running = Mutex()
    private var sequence = 0L
    @Volatile var completedSearch = 0L
        private set
    @Volatile var searchNumber = 0L
        private set

    val result: StateFlow<DiscoveryResult> = found.asStateFlow()

    // Counts for the whole connection. Another bus has other ECUs, so it starts again.
    private var vinAttempts = 0
    private var serialAttempts = 0
    private var calibrationAttempts = 0
    private var identityBus: Protocol? = null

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
                    val identity = nextIdentity()
                    if (identity == null && !snapshot.identity.complete) {
                        found.update { it.identified() }
                        identified()
                        continue
                    }
                    val page = if (identity == null) snapshot.unresolved.firstOrNull { asked.getOrDefault(it, 0) < TRIES } else null
                    val command = identity ?: page?.let(ObdCommands::supportPage) ?: break
                    if (page != null) asked.merge(page, 1, Int::plus)
                    val reply = session.ask(command, Lane.Discovery)
                    if (reply.restarted) {
                        // Re-evaluate page zero before deciding which pages still exist.
                        if (!search(asked)) break
                        continue
                    }
                    val car = (reply as? ExchangeResult.Replied)?.exchange?.car
                    if (car == null) {
                        if (command.ecu != null && session.car.value is CarState.Answering) continue
                        break
                    }
                    if (page != null) add(page, car)
                    else {
                        found.update { it.with(command, car.answers, now(), session.firmware) }
                        identified()
                    }
                }
            }
            // A lost link or a silent car leaves the question open.
            if (session.car.value is CarState.Answering && !session.lost.isCompleted) {
                completedSearch = searchNumber
                found.update { it.identified() }
                identified()
            }
        } finally {
            running.unlock()
        }
    }

    private fun nextIdentity(): ReadCommand<*>? {
        val snapshot = found.value
        val identity = snapshot.identity
        if (identity.complete) return null
        val bus = (snapshot.protocol as? Evidence.Known)?.value
        if (bus != identityBus) {
            vinAttempts = 0
            serialAttempts = 0
            calibrationAttempts = 0
            identityBus = bus
        }
        val main = (MainEcu.of(snapshot, chosenEcu(snapshot)) as? MainEcu.Found)?.ecu
        val ecu = main?.takeIf { bus?.isCan == true && it in snapshot.ecus && bus.isEcu(it) }
        val needVin = identity.freshVin(main) == null
        val needSerial = snapshot.engineSerial(main) == null
        val needCalibration = identity.lacks(ObdCommands.calibration)
        if (needVin && vinAttempts == 0) {
            vinAttempts++
            return ObdCommands.vin
        }
        if (needSerial && serialAttempts == 0 && ecu != null && bus != null) {
            serialAttempts++
            return ObdCommands.engineSerial(bus, ecu)
        }
        if (needCalibration && calibrationAttempts == 0) {
            calibrationAttempts++
            return ObdCommands.calibration
        }
        if (needVin && vinAttempts < TRIES) {
            vinAttempts++
            return retry().retryVin(bus, ecu)
        }
        if (needSerial && serialAttempts < TRIES && ecu != null && bus != null) {
            serialAttempts++
            return ObdCommands.engineSerial(bus, ecu)
        }
        if (needCalibration && calibrationAttempts < TRIES) {
            calibrationAttempts++
            return ObdCommands.calibration
        }
        return null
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
            found.update { it.reopened() }
        }
        sequence = page.sequence
        searchNumber = page.search
        asked.merge(0, 1, Int::plus)
        add(0, checkNotNull(page.reply.exchange.car))
    }

    private fun add(page: Int, car: CarReply) {
        found.update { it.with(car.protocol, page, car.answers, now(), session.firmware) }
    }

    private companion object {
        const val TRIES = 2
    }
}

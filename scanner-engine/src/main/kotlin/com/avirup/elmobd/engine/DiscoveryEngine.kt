package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.ObdCommands
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// The wall clock is only for display. The session owns the cached search reply.
// "known" is what earlier connections to this car found.
internal class DiscoveryEngine(private val session: ScannerSession, known: DiscoveryResult = DiscoveryResult(session.vehicle),
                      private val now: () -> Long = System::currentTimeMillis) {
    init { require(known.vehicle === session.vehicle) { "Discovery belongs to another vehicle" } }

    private val found = MutableStateFlow(known)
    private val running = Mutex()
    private var sequence = 0L
    private var searchNumber = 0L

    val result: StateFlow<DiscoveryResult> = found.asStateFlow()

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
                    val page = found.value.unresolved.firstOrNull { asked.getOrDefault(it, 0) < TRIES } ?: break
                    asked.merge(page, 1, Int::plus)
                    val reply = session.ask(ObdCommands.supportPage(page), Lane.Discovery)
                    if (reply.restarted) {
                        // Re-evaluate page zero before deciding which pages still exist.
                        if (!search(asked)) break
                        continue
                    }
                    val car = (reply as? ExchangeResult.Replied)?.exchange?.car ?: break
                    add(page, car)
                }
            }
        } finally {
            running.unlock()
        }
    }

    private suspend fun search(asked: MutableMap<Int, Int>): Boolean {
        // A live reply can establish a new bus even if the following page-zero search fails.
        val bus = (session.car.value as? CarState.Answering)?.protocol
        val previous = found.value.protocol
        if (bus != null && previous is Evidence.Known && previous.value != bus) {
            found.value = DiscoveryResult(found.value.vehicle)
        }
        if (bus == null || session.pageZero.value == null) session.findCar()
        acceptLatest(asked)
        return session.car.value is CarState.Answering && session.pageZero.value != null
    }

    private fun acceptLatest(asked: MutableMap<Int, Int>) {
        val page = session.pageZero.value ?: return
        if (page.sequence == sequence) return
        if (page.search != searchNumber && searchNumber != 0L) found.value = found.value.reopened()
        sequence = page.sequence
        searchNumber = page.search
        asked.merge(0, 1, Int::plus)
        add(0, checkNotNull(page.reply.exchange.car))
    }

    private fun add(page: Int, car: CarReply) {
        found.value = found.value.with(car.protocol, page, car.answers, now(), session.firmware)
    }

    private companion object {
        const val TRIES = 2
    }
}

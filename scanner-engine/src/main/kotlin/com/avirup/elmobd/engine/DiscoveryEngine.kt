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
class DiscoveryEngine(private val session: ScannerSession, known: DiscoveryResult,
                      private val now: () -> Long = System::currentTimeMillis) {
    private val found = MutableStateFlow(known)
    private val running = Mutex()
    private var firstSeen: CarReply? = null

    val result: StateFlow<DiscoveryResult> = found.asStateFlow()

    // Concurrent callers join the active pass. A later pass retries only missing pages.
    suspend fun run() {
        if (!running.tryLock()) return running.withLock { }
        try {
            val asked = mutableMapOf<Int, Int>()
            // The initial protocol search has its own timeout.
            if (!search(asked)) return
            withTimeoutOrNull(Timing.DISCOVERY) {
                while (true) {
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
            firstSeen = null
        }
        val first = (session.findCar() as? ExchangeResult.Replied)?.exchange?.car ?: return false
        if (first !== firstSeen) {
            asked.merge(0, 1, Int::plus)
            add(0, first)
            firstSeen = first
        }
        return session.car.value is CarState.Answering
    }

    private fun add(page: Int, car: CarReply) {
        found.value = found.value.with(car.protocol, page, car.answers, now(), session.firmware)
    }

    private companion object {
        const val TRIES = 2
    }
}

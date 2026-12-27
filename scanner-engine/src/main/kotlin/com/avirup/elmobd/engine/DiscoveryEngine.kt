package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.VehicleScope
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

// Finds out which standard readings each ECU supports. "now" is the wall clock, only for display.
class DiscoveryEngine(private val session: ScannerSession, vehicle: VehicleScope,
                      private val now: () -> Long = System::currentTimeMillis) {
    private val found = MutableStateFlow(DiscoveryResult(vehicle))
    private var firstHeard: Duration? = null

    // Grows with every page, so readings can start after the first one.
    val result: StateFlow<DiscoveryResult> = found.asStateFlow()

    // Returns when everything is known, the time is up, or the car or the link is gone. Running it again
    // asks only for what is still missing.
    suspend fun run() {
        // Finding the car has its own time limit. Its first reply is already page 0.
        val first = session.findCar()
        val heard = (first as? ExchangeResult.Replied)?.exchange?.received
        // The session keeps this reply. Adding it again would make an old answer look new.
        if (heard == null || heard != firstHeard) {
            if (!add(0, first)) return
            firstHeard = heard
        }
        withTimeoutOrNull(Timing.DISCOVERY) {
            val asked = mutableMapOf(0 to 1)
            while (true) {
                val page = found.value.unresolved.firstOrNull { asked.getOrDefault(it, 0) < TRIES } ?: break
                asked.merge(page, 1, Int::plus)
                if (!add(page, session.ask(ObdCommands.supportPage(page), Lane.Discovery))) break
            }
        }
    }

    // False when asking on is useless.
    private fun add(page: Int, result: ExchangeResult<*>): Boolean {
        // The next request sets the adapter up again.
        if (result.restarted) return true
        val car = (result as? ExchangeResult.Replied)?.exchange?.car ?: return false
        found.value = found.value.with(car.protocol, page, car.answers, now(), session.firmware)
        return true
    }

    private companion object {
        const val TRIES = 2
    }
}

package com.avirup.elmobdscanner

internal data class RestoredPairing(val session: TuneSession?, val memory: PollMemory,
    val ordinary: Map<String,Evidence>, val storageError: Boolean) {
    // The same connection as for a car that was never seen.
    fun unknown(): RestoredPairing {
        val plain = session?.let { TuneSession(it.pair,null,known = false) {} }
        return RestoredPairing(plain,plain?.memory ?: PollMemory(),emptyMap(),storageError)
    }
}

// Load performance only for the exact scanner configuration after releasing the lease.
internal class PairingStore(private val store: CapabilityStore, private val storageError: () -> Unit) {
    fun restore(match: VehicleMatch): RestoredPairing {
        val pair = match.pair
        val ids = match.commands
        var failed = false
        val prior = if (pair != null && BuildConfig.DIAGNOSTICS) runCatching {
            store.connect(pair,ids)
        }.onFailure { failed = true }.getOrNull().orEmpty() else emptyMap()
        val session = pair?.let {
            runCatching { makeSession(it,ids) }.getOrElse { _ ->
                failed = true
                TuneSession(it,null) {}
            }
        }
        val memory = session?.memory ?: PollMemory()
        memory.restore(prior)
        // An optimizer checkpoint takes precedence over earlier failed
        // trials of the same command with other timing settings.
        session?.tune?.let(memory::verified)
        return RestoredPairing(session,memory,prior,failed)
    }

    // Serialize optimizer checkpoints and reconnect reads without blocking the UI.
    private val planIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun makeSession(pair: Pairing, ids: Set<String>): TuneSession {
        val key = pair.key
        val plan = if (key != null && "010C" in ids && "010D" in ids) {
            planIo.submit<Tune?> {
                Tune.parse(store.loadPlan(key),ids,pair.ecu)
            }.get()
        } else null
        return TuneSession(pair,plan) { value ->
            if (key != null) planIo.execute {
                runCatching { store.savePlan(key,value) }.onFailure { storageError() }
            }
        }
    }
}

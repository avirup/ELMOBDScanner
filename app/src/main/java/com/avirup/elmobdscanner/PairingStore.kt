package com.avirup.elmobdscanner

import android.content.SharedPreferences

internal data class RestoredPairing(val session: TuneSession?, val memory: PollMemory,
    val ordinary: Map<String,Evidence>, val legacy: Map<String,Evidence>, val storageError: Boolean)

// Load performance only for the exact scanner configuration after releasing the lease.
internal class PairingStore(private val store: CapabilityStore, private val history: SharedPreferences,
                            private val storageError: () -> Unit) {
    fun restore(match: VehicleMatch): RestoredPairing {
        val pair = match.pair
        val ids = match.commands
        var failed = false
        val prior = if (pair != null && BuildConfig.DIAGNOSTICS) runCatching {
            store.connect(pair,ids)
        }.onFailure { failed = true }.getOrNull().orEmpty() else emptyMap()
        val legacy = if (BuildConfig.DIAGNOSTICS && pair?.key != null)
            runCatching { store.legacySummaries(pair.key) }.onFailure { failed = true }
                .getOrNull().orEmpty() else emptyMap()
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
        return RestoredPairing(session,memory,prior,legacy,failed)
    }

    // Serialize optimizer checkpoints and reconnect reads without blocking the UI.
    private val planIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun makeSession(pair: Pairing, ids: Set<String>): TuneSession {
        val key = pair.key
        val plan = if (key != null && "010C" in ids && "010D" in ids) {
            planIo.submit<Tune?> {
                val text = store.loadPlan(key,history.getString(key,null))
                history.edit().remove(key).apply()
                Tune.parse(text,ids,pair.ecu)
            }.get()
        } else null
        return TuneSession(pair,plan) { value ->
            if (key != null) planIo.execute {
                runCatching { store.savePlan(key,value) }.onFailure { storageError() }
            }
        }
    }
}

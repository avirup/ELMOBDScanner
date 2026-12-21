package com.avirup.elmobdscanner

// Retain old filename suffixes for History and trip analysis.
internal enum class Profile(val title: String) {
    Driving("Driving"), Fuel("Fuel analysis"), Electrical("Electrical"), Engine("Engine diagnostics")
}

// The manual lab needs the original Fuel weights as a stable benchmark.
internal class BenchmarkPolling(commands: List<String>) {
    private class Slot(val command: String, val weight: Double) {
        var credit = 0.0
        var failures = 0
        var retryAt = 0L
        var sampled = false
    }

    private val weights = mapOf("010C" to 1.8, "010B" to 1.8, "010D" to 1.0,
        "0103" to 0.4, "0111" to 0.4, "010F" to 0.2, "0106" to 0.2)
    private val background = commands.filter { it !in weights && it !in snapshotCommands }
    private val slots = commands.associateWith {
        Slot(it, weights[it] ?: (0.2 / background.size.coerceAtLeast(1)))
    }
    private var turn = 0

    fun next(now: Long, allowed: (String) -> Boolean = { true }): String? {
        val available = slots.values.filter { now >= it.retryAt && allowed(it.command) }
        // Interleave first readings instead of blocking fast signals behind a full scan.
        val fresh = available.firstOrNull { !it.sampled && it.failures == 0 }
        if (turn++ % 4 == 0 && fresh != null) return fresh.command
        val eligible = available.filter { !it.sampled || it.command !in snapshotCommands }
        if (eligible.isEmpty()) return null
        val total = eligible.sumOf { it.weight }
        eligible.forEach { it.credit += it.weight }
        val chosen = eligible.maxBy { it.credit }
        chosen.credit -= total
        return chosen.command
    }

    fun accept(tx: Transaction) {
        val slot = slots[tx.command] ?: return
        if (tx.samples.any { it.quality == "valid" }) {
            slot.sampled = true
            slot.failures = 0
            slot.retryAt = 0
        } else {
            slot.credit = 0.0
            slot.retryAt = tx.endMs + (2000L shl slot.failures.coerceAtMost(5)).coerceAtMost(60000L)
            slot.failures++
        }
    }
}

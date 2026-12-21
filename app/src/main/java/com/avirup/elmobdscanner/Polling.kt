package com.avirup.elmobdscanner

// Weights express relative shares of measured capacity, not guaranteed frequencies.
enum class Profile(val title: String, val weights: Map<String, Double>) {
    Driving("Driving", mapOf("010C" to 2.5, "010D" to 1.5, "010B" to 1.0,
        "0142" to 0.33, "0105" to 0.2, "010F" to 0.1, "0104" to 0.2)),
    Fuel("Fuel analysis", mapOf("010C" to 1.8, "010B" to 1.8, "010D" to 1.0,
        "0103" to 0.4, "0111" to 0.4, "010F" to 0.2, "0106" to 0.2)),
    Electrical("Electrical", mapOf("0142" to 2.4, "ATRV" to 2.4,
        "010C" to 0.8, "0104" to 0.2)),
    Engine("Engine diagnostics", mapOf("010C" to 1.3, "010B" to 0.9, "0106" to 0.9,
        "0114" to 1.0, "010E" to 0.6, "0111" to 0.4, "012E" to 0.4, "0104" to 0.3))
}

internal val snapshotCommands = setOf("0113", "011C", "0121", "0130", "0131")

internal class Polling(commands: List<String>, profile: Profile, visible: Set<String> = emptySet()) {
    private class Slot(val command: String, val weight: Double) {
        var credit = 0.0
        var failures = 0
        var retryAt = 0L
        var sampled = false
    }

    // In dashboard preview, favour speed and RPM and reserve slots for visible widgets.
    // Actual recordings keep the selected profile's original weights.
    private val weights = if (visible.isEmpty()) profile.weights else
        visible.associateWith { 0.35 } + mapOf("010C" to 2.0, "010D" to 1.6, "010B" to 0.8)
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
        val slot = slots.getValue(tx.command)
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

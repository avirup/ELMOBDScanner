package com.avirup.elmobd.engine

// Cumulative within one recorded connection. A rate with no denominator is unknown.
data class PollingHealth(val activeMs: Long, val groups: Long, val complete: Long, val values: Long,
                         val retries: Long, val fallbackMs: Long) {
    val successRate get() = if (groups == 0L) null else complete.toDouble() / groups
    val valuesPerSecond get() = if (activeMs == 0L) null else values * 1000.0 / activeMs
}

internal data class PollResult(val grouped: Boolean, val complete: Boolean, val retry: Boolean,
                               val values: Int, val fallbackLeftMs: Long)

internal class PollingCounter {
    private var last: Long? = null
    private var remaining = 0L
    private var total = PollingHealth(0, 0, 0, 0, 0, 0)

    fun add(sent: Long, received: Long, result: PollResult): PollingHealth {
        val elapsed = (received - (last ?: sent)).coerceAtLeast(0)
        // A recording can begin partway through an existing cooldown.
        val fallback = if (last == null && result.fallbackLeftMs > 0 && !result.retry) elapsed
            else minOf(remaining, elapsed)
        last = received
        remaining = result.fallbackLeftMs
        total = PollingHealth(total.activeMs + elapsed,
            total.groups + if (result.grouped) 1 else 0,
            total.complete + if (result.grouped && result.complete) 1 else 0,
            total.values + result.values, total.retries + if (result.retry) 1 else 0,
            total.fallbackMs + fallback)
        return total
    }
}

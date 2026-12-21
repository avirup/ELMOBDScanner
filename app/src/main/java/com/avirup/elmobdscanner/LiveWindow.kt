package com.avirup.elmobdscanner

import androidx.compose.runtime.*

internal data class TrendPoint(val ms: Long, val value: Double)
internal data class Signal(
    val name: String, val unit: String = "", val current: String = "—",
    val low: Double? = null, val high: Double? = null,
    val points: List<TrendPoint> = emptyList(), val updated: Long = 0L
)

// Main-thread snapshots keep the UI independent of CSV output and polling.
internal class LiveWindow {
    val signals = mutableStateMapOf<String, Signal>()
    var raw by mutableStateOf<List<Transaction>>(emptyList())
        private set

    var flagsInterval by mutableLongStateOf(0L)
        private set

    fun accessories(now: Long): AccessoryState? {
        val signal = signals["2104"] ?: return null
        if (now - signal.updated > 8000) return null
        return accessoryState(signal.current.removePrefix("0x").toIntOrNull(16))
    }

    fun clear() {
        flagsInterval = 0L
        signals.clear()
        raw = emptyList()
    }

    fun accept(tx: Transaction) {
        raw = listOf(tx) + raw.take(99)
        val cmd = tx.command
        if (cmd == "2104") {
            val payload = blockData(cmd, tx.raw)
            val flags = flagByte(payload)
            flagsInterval = signals[cmd]?.let { tx.endMs - it.updated } ?: 0L
            signals[cmd] = Signal("2104 b4", current = flags?.let { "0x" + hex(it) } ?: "—", updated = tx.endMs)
            return
        }
        if (!cmd.startsWith("01") && cmd != "ATRV") return
        val first = tx.samples.firstOrNull() ?: return
        for ((index, sample) in tx.samples.filter { it.source == first.source }.withIndex()) {
            val id = if (index == 0) cmd else "$cmd.$index"
            val old = signals[id] ?: Signal(sample.signal)
            val valid = sample.quality == "valid"
            val n = if (valid) sample.value.toDoubleOrNull() else null
            val points = old.points.dropWhile { tx.endMs - it.ms > 60000 }.takeLast(1199)
            signals[id] = old.copy(
                updated = tx.endMs, unit = sample.unit.ifEmpty { old.unit },
                current = if (valid) sample.value else sample.quality,
                low = if (n == null) old.low else minOf(old.low ?: n, n),
                high = if (n == null) old.high else maxOf(old.high ?: n, n),
                points = if (n == null) points else points + TrendPoint(tx.endMs, n)
            )
        }
    }
}

internal fun Profile.displayOrder(commands: List<String>): List<String> {
    val priority = weights.keys.toList()
    return commands.sortedWith(compareByDescending<String> { weights[it] ?: 0.0 }
        .thenBy { it in snapshotCommands }
        .thenBy { priority.indexOf(it) })
}

internal fun signalName(id: String) = when (id) {
    "ATRV" -> "Adapter voltage"
    "0101.1" -> "Readiness"
    "0114.1" -> "Oxygen B1S1 trim"
    else -> names[id.drop(2).toIntOrNull(16)] ?: id
}

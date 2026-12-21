package com.avirup.elmobdscanner

import androidx.compose.runtime.*

internal data class TrendPoint(val ms: Long, val value: Double)
internal data class Signal(
    val name: String, val unit: String = "", val current: String = "—",
    val low: Double? = null, val high: Double? = null,
    val points: List<TrendPoint> = emptyList(), val updated: Long = 0L, val source: String? = null
)

// Main-thread snapshots keep the UI independent of CSV output and polling.
internal class LiveWindow {
    val signals = mutableStateMapOf<String, Signal>()
    var raw by mutableStateOf<List<Transaction>>(emptyList())
        private set

    fun clear() {
        derived = DerivedStream()
        signals.clear()
        raw = emptyList()
    }

    private var derived = DerivedStream()
    fun preview(tx: Transaction) {
        accept(tx)
        derived.accept(tx)?.let(::accept)
    }

    fun alternative(tx: Transaction) {
        val last = signals[tx.command]
        if (last != null && last.current != "—" &&
            tx.endMs - last.updated <= measurements.getValue(tx.command).expiryMs) return
        accept(tx)
    }

    fun accept(tx: Transaction) {
        raw = listOf(tx) + raw.take(99)
        val cmd = tx.command
        val definition = outputs[cmd]?.takeIf { it.confidence.displayable } ?: return
        // Keep all responders in the log. A mixed source is ambiguous on a gauge.
        val singleSource = tx.samples.map { it.source }.distinct().size == 1
        for (index in 0 until definition.fields) {
            val sample = tx.samples.getOrNull(index)?.takeIf { singleSource }
            val id = if (index == 0) cmd else "$cmd.$index"
            val old = signals[id]?.takeIf { sample == null || it.source == sample.source } ?: Signal(signalName(id))
            val valid = sample?.takeIf { it.quality == "valid" || (cmd in calculated && it.quality == "derived") }
            val n = valid?.value?.toDoubleOrNull()
            val points = old.points.dropWhile { tx.endMs - it.ms > 60000 }.takeLast(1199)
            signals[id] = old.copy(
                source = sample?.source ?: old.source, updated = tx.endMs, unit = valid?.unit ?: old.unit,
                current = valid?.value ?: "—",
                low = if (n == null) old.low else minOf(old.low ?: n, n),
                high = if (n == null) old.high else maxOf(old.high ?: n, n),
                points = if (n == null) points else points + TrendPoint(tx.endMs, n)
            )
        }
    }
}

internal fun signalName(id: String) = outputs[id]?.label ?: id

package com.avirup.elmobdscanner

import kotlin.math.ceil

// Fixed storage even during an all-day drive. Latencies over 10 seconds share the last bin.
internal class Durations {
    private val bins = IntArray(10002)
    var count = 0
        private set
    var total = 0L
        private set
    fun add(ms: Long) {
        bins[ms.coerceIn(0,10001).toInt()]++
        count++
        total += ms
    }
    private fun percentile(p: Double): String {
        if (count == 0) return "—"
        var need = ceil(count*p).toInt()
        for (i in bins.indices) {
            need -= bins[i]
            if (need <= 0) return if (i==10001) ">10000" else i.toString()
        }
        return "—"
    }
    override fun toString() = "median " + percentile(.5) + " · p95 " + percentile(.95) + " ms"
}

internal class AcquisitionStats(private val critical: Collection<String>) {
    private val latency = Durations()
    private val last = mutableMapOf<String,Long>()
    private var start = -1L
    private var end = 0L
    private var requested = 0
    private var valid = 0
    private var misses = 0
    private var longest = 0L
    private var timeouts = 0
    var errors = 0
        private set
    val seconds get() = (end-start).coerceAtLeast(1)/1000.0
    val throughput get() = valid/seconds
    val gap get() = maxOf(longest, critical.maxOfOrNull { end-(last[it] ?: start) } ?: 0L)
    fun add(tx: Transaction) {
        if (start < 0) start = tx.startMs
        end = tx.endMs
        latency.add(end-tx.startMs)
        val ids = members(tx.command)
        val standard = tx.command.startsWith("01")
        if (standard) requested += ids.size
        if (tx.samples.any { it.quality=="Timeout" }) timeouts++
        if (!tx.received) { errors++; return }
        if (!standard) return
        valid += ids.size
        for (id in ids.filter { it in critical }) {
            val age = end - (last.put(id,end) ?: start)
            longest = maxOf(longest,age)
            if (age > measurements.getValue(id).intervalMs) misses++
        }
    }
    fun report() = buildString {
        appendLine("%.2f valid PID/s · %d/%d PID values · %.1f s".format(throughput,valid,requested,seconds))
        appendLine("Requests " + latency.count + " · " + latency + " · errors $errors · timeouts $timeouts")
        appendLine("Longest critical gap $gap ms · $misses late critical updates")
    }
}

internal val Transaction.received get() = samples.any { it.quality == "valid" }

// Standard readings offered for a comparison, in this order.
internal val referenceChoices = listOf("010C","010B","010D","0105","010F","0111","0104","0142","0114","0106","012E","0103")

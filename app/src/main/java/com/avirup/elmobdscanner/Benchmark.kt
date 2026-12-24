package com.avirup.elmobdscanner

import android.os.SystemClock
import java.util.Locale
import kotlin.math.ceil

private const val WINDOW_MS = 15_000L
private const val RPM = "010C"

private fun Double.display() = "%.2f".format(Locale.US, this)
private val Transaction.valid get() = samples.any { it.quality == "valid" }

private class Window(val label: String, val commands: List<String>) {
    val start = SystemClock.elapsedRealtime()
    val deadline = start + WINDOW_MS
    private val times = commands.associateWith { mutableListOf<Long>() }
    private val delays = mutableListOf<Long>()
    private var failures = 0
    private var late = 0

    fun add(tx: Transaction) {
        if (tx.endMs > deadline) {
            late++
            return
        }
        // Count a command once even when several ECUs supplied readings.
        if (tx.valid) {
            times.getValue(tx.command).add(tx.endMs)
            delays.add(tx.endMs - tx.startMs)
        } else failures++
    }

    fun summary() = buildString {
        appendLine("$label · ${WINDOW_MS / 1000} s")
        val count = delays.size + failures
        appendLine("${delays.size}/$count valid · ${(delays.size * 1000.0 / WINDOW_MS).display()} requests/s")
        appendLine("$failures invalid · $late late (excluded)")
        for ((command, completed) in times) {
            val name = names[command.drop(2).toInt(16)]
            val rate = completed.size * 1000.0 / WINDOW_MS
            val gap = completed.zipWithNext { a, b -> b - a }.maxOrNull()
            appendLine("$command $name · ${rate.display()} Hz · max gap ${gap?.let { "$it ms" } ?: "—"}")
        }
        if (delays.isNotEmpty()) {
            delays.sort()
            fun percentile(p: Double) = delays[ceil(p * delays.size).toInt() - 1]
            val median = (delays[(delays.size - 1) / 2] + delays[delays.size / 2]) / 2.0
            appendLine("Latency (ms) · mean ${delays.average().display()} · median $median")
            append("p95 ${percentile(0.95)} · p99 ${percentile(0.99)}")
        }
    }
}

internal fun benchmark(
    commands: List<String>,
    stopped: () -> Boolean,
    progress: (String) -> Unit,
    request: (String, String, Long) -> Transaction
): String {
    val reports = mutableListOf<String>()
    fun finish(note: String) = (reports + note).joinToString("\n\n")
    progress("Checking RPM and comparison sensor…")
    if (stopped()) return "Cancelled"
    if (!request(RPM, "probe", Long.MAX_VALUE).valid) return "No valid RPM reply. Check ignition and rediscover."
    val preferred = listOf("010D", "010B", "0105", "0111", "0104", "010F")
    val candidates = (preferred + commands).distinct().filter { it in commands && it != RPM && it != "ATRV" }
    val other = candidates.firstOrNull { !stopped() && request(it, "probe", Long.MAX_VALUE).valid }
    val stages = listOfNotNull(
        "B03" to listOf(RPM),
        other?.let { "B04" to listOf(RPM, it) }
    )
    var nextGuard = SystemClock.elapsedRealtime() + 3000L
    for ((stage, pids) in stages) {
        val window = Window(stage, pids)
        var index = 0
        var shown = -1L
        while (!stopped()) {
            val remaining = window.deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            val seconds = (remaining + 999) / 1000
            if (seconds != shown) {
                progress("$stage · ${pids.joinToString(" + ")} · $seconds s left")
                shown = seconds
            }
            // Guard traffic consumes wall time but never earns a benchmark sample.
            if (SystemClock.elapsedRealtime() >= nextGuard) {
                if (!request("010D", "guard", Long.MAX_VALUE).stationary())
                    throw java.io.IOException("Stationary speed check lost")
                nextGuard = SystemClock.elapsedRealtime() + 3000L
                continue
            }
            val tx = request(pids[index], stage, window.deadline)
            window.add(tx)
            index = (index + 1) % pids.size
            if (!tx.valid) Thread.sleep(100)
        }
        if (stopped()) return finish("Cancelled during $stage. Partial samples saved in CSV.")
        reports += window.summary()
    }
    return finish(if (other == null) "B04 skipped. No other advertised sensor returned a valid reading."
        else "Use B04 rates to plan dashboard refresh. These rates include CSV logging.")
}

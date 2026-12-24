package com.avirup.elmobdscanner

import java.io.IOException

// A bounded rotation over the test's frozen references. Alternate critical and
// supporting groups. A rejected group falls back to singles for this run only.
internal class DiagnosticSchedule(commands: List<String>, grouped: Boolean) {
    private val rotation = ArrayDeque<String>()
    private val retryAt = mutableMapOf<String, Long>()
    private val failures = mutableMapOf<String, Int>()

    init {
        val ids = commands.distinct()
        require(ids.isNotEmpty())
        val (primary, other) = ids.partition { it in criticalPids }
        fun wires(list: List<String>): List<String> {
            if (!grouped) return list
            val (single, dynamic) = list.partition { it in snapshotCommands || !it.startsWith("01") }
            return dynamic.chunked(3).map(::groupCommand) + single
        }
        val fast = wires(primary)
        val slow = wires(other)
        repeat(maxOf(fast.size, slow.size)) { i ->
            if (fast.isNotEmpty()) rotation.addLast(fast[i % fast.size])
            slow.getOrNull(i)?.let(rotation::addLast)
        }
    }
    val wires = rotation.toList()

    fun next(now: Long): String? {
        repeat(rotation.size) {
            val cmd = rotation.removeFirst()
            rotation.addLast(cmd)
            if (now >= (retryAt[cmd] ?: 0L)) return cmd
        }
        return null
    }

    fun accept(tx: Transaction) {
        val cmd = tx.command
        if (tx.received) {
            failures.remove(cmd)
            retryAt.remove(cmd)
            if (cmd in snapshotCommands) rotation.removeAll { it == cmd }
            return
        }
        val ids = members(cmd)
        if (ids.size > 1) {
            rotation.removeAll { it == cmd }
            ids.asReversed().forEach { rotation.addFirst(it) }
        } else {
            val n = (failures[cmd] ?: 0) + 1
            failures[cmd] = n
            retryAt[cmd] = tx.endMs + if (cmd in criticalPids) 2000L else
                minOf(60_000L, 2000L shl (n - 1).coerceAtMost(5))
        }
    }
}

internal fun runDiagnosticDrive(commands: List<String>, pair: Pairing?, compare: Boolean,
    research: ResearchPlan, additional: Set<String>, capture: FullCapture?,
    stopped: () -> Boolean, status: (String) -> Unit, now: () -> Long,
    request: (String, String) -> Transaction) {
    val poll = DiagnosticSchedule(commands, pair != null)
    if (capture != null) {
        runFullDiagnosticDrive(commands, pair, capture, stopped, status, now, poll, additional, request)
        return
    }
    val budget = ResearchBudget(research, commands)
    var addressed = false
    fun setup(cmd: String) = request(cmd,"setup").samples.singleOrNull()?.value
    fun restore() {
        if (addressed && setup("ATSH7DF") != "OK") throw IOException("Restore failed. Rediscover.")
        addressed = false
    }
    try {
        if (compare && !stopped() && setup("ATDPN") in setOf("6","A6") && !stopped()) {
            val cal = request("0904","setup").samples.singleOrNull { it.source == "7E8" }
            if (cal?.value == Definitions.EON_CAL && !stopped()) {
                addressed = true
                if (setup("ATSH7E0") != "OK" || (!stopped() &&
                        request("010C","live").samples.none { it.source == "7E8" && it.quality == "valid" })) restore()
            }
        }
        status(when {
            addressed -> "Recording · standard + Hyundai"
            compare -> "Recording · standard only (comparison unavailable)"
            else -> "Recording · guided OBD"
        })
        val extra = ArrayDeque(additional.filterNot { it in commands })
        var nextExtra = now() + 3000
        fun standard(cmd: String): Transaction {
            val tx = request(cmd,"live")
            poll.accept(tx)
            if (addressed) budget.observe(tx)
            return tx
        }
        while (!stopped()) {
            val cmd = poll.next(now())
            if (cmd == null) { Thread.sleep(100); continue }
            val reading = standard(cmd)
            if (!stopped() && extra.isNotEmpty() && now() >= nextExtra) {
                val id = extra.removeFirst()
                val result = request(id, "diagnostic-live")
                if (result.received) extra.addLast(id)
                nextExtra = now() + 3000
            }
            if (!addressed || stopped() || !reading.received) continue
            val (block,ref) = budget.slot(now()) ?: continue
            if (ref!=null && !standard(ref).received) continue
            if (stopped()) break
            budget.accept(request(block,"hyundai-live"))
        }
    } catch (e: TransportLost) {
        // A new socket is reset by discovery. Never send another command on a lost prompt.
        addressed = false
        throw e
    } finally {
        restore()
    }
}

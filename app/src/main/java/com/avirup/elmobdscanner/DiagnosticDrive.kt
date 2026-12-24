package com.avirup.elmobdscanner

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

// Standard readings for the whole drive. Readings verified by the scan before it are added
// every few seconds and dropped at the first missing reply.
internal fun runDiagnosticDrive(commands: List<String>, grouped: Boolean, additional: Set<String>,
    stopped: () -> Boolean, status: (String) -> Unit, now: () -> Long, request: (String, String) -> Transaction) {
    val poll = DiagnosticSchedule(commands, grouped)
    status("Recording · guided OBD")
    val extra = ArrayDeque(additional.filterNot { it in commands })
    var nextExtra = now() + 3000
    while (!stopped()) {
        val cmd = poll.next(now())
        if (cmd == null) { Thread.sleep(100); continue }
        poll.accept(request(cmd,"live"))
        if (!stopped() && extra.isNotEmpty() && now() >= nextExtra) {
            val id = extra.removeFirst()
            if (request(id,"diagnostic-live").received) extra.addLast(id)
            nextExtra = now() + 3000
        }
    }
}

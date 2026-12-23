package com.avirup.elmobdscanner

// Exercise the same schedule and decoder as a trip. Extra safety checks take
// time but do not earn throughput credit. Count PIDs, not secondary fields.
internal fun verifyPolling(commands: List<String>, session: TuneSession, stopped: () -> Boolean,
                           now: () -> Long, request: (String) -> Transaction): String {
    val schedule = TunedSchedule(commands,session) { criticalPids.toSet() }
    fun parked(): Boolean {
        if (stopped()) return false
        val speed = request("010D").samples.singleOrNull()
        return speed?.source == session.pair.ecu && speed.quality == "valid" && speed.value.toDoubleOrNull() == 0.0
    }
    if (!parked()) return "Stopped · stationary speed required"
    val rpm = request("010C").samples.singleOrNull()
    if (rpm?.source!=session.pair.ecu || rpm.quality!="valid" || (rpm.value.toDoubleOrNull() ?: 0.0)<=0)
        return "Stopped · running engine required"
    val stats = AcquisitionStats(criticalPids.filter { it in commands })
    val start = now()
    val counts = mutableMapOf<String,Int>()
    val last = mutableMapOf<String,Long>()
    val gaps = mutableMapOf<String,Long>()
    val groups = mutableMapOf<String,Int>()
    var sinceSpeed = 0
    var failures = 0
    var reason = "Polling verification complete"
    while (now()-start < 30000 && !stopped()) {
        if (sinceSpeed >= 4) {
            if (!parked()) { reason = "Stopped · speed missing or vehicle moving"; break }
            sinceSpeed = 0
        }
        if (stopped()) break
        val cmd = schedule.next(now())
        if (cmd == null) {
            reason = "Stopped · no eligible readings"
            break
        }
        val tx = request(cmd)
        stats.add(tx)
        schedule.accept(tx)
        sinceSpeed++
        if (!tx.received) {
            failures++
            if ("010D" in members(cmd)) { reason="Stopped · stationary check lost"; break }
            continue
        }
        if ("010C" in members(cmd) && (tx.logical().first { it.command=="010C" }.samples.first().value.toDoubleOrNull() ?: 0.0)<=0) {
            reason="Stopped · engine stopped"
            break
        }
        val ids = members(cmd)
        if ("010D" in ids) {
            val speed = tx.logical().first { it.command == "010D" }.samples.singleOrNull()
            if (speed?.value?.toDoubleOrNull() != 0.0) { reason = "Stopped · vehicle moving"; break }
            sinceSpeed = 0
        }
        if (ids.size > 1) groups[cmd] = (groups[cmd] ?: 0)+1
        for (id in ids.filter { it.startsWith("01") }) {
            counts[id] = (counts[id] ?: 0)+1
            val previous = last.put(id,tx.endMs) ?: start
            gaps[id] = maxOf(gaps[id] ?: 0L,tx.endMs-previous)
        }
    }
    val end = now()
    val seconds = (end-start).coerceAtLeast(1)/1000.0
    return buildString {
        appendLine(if (stopped()) "Stopped · partial verification" else reason)
        appendLine("%.2f PID values/s · %.1f s · %d failed requests".format(counts.values.sum()/seconds,seconds,failures))
        for (id in criticalPids.filter { it in commands }) {
            val gap = maxOf(gaps[id] ?: 0L,end-(last[id] ?: start))
            appendLine("${measurements.getValue(id).label} · %.2f Hz · longest gap %d ms".format((counts[id] ?: 0)/seconds,gap))
        }
        append(stats.report().substringAfter("\n"))
        appendLine("Successful grouped requests")
        appendLine(groups.entries.joinToString("\n") { "${it.key} × ${it.value}" }.ifEmpty { "None" })
    }
}

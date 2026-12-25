package com.avirup.elmobdscanner

internal fun members(cmd: String) = if (!cmd.startsWith("01")) listOf(cmd) else
    cmd.drop(2).chunked(2).filter { it.length==2 }.map { "01$it" }

internal fun Transaction.logical(): List<Transaction> {
    if (!command.startsWith("01") || command.length==4) return listOf(this)
    val ids = members(command)
    var pos = 0
    return ids.map { id ->
        val fields = if (!received) samples else {
            val size = measurements.getValue(id).fields
            samples.subList(pos,pos+size).also { pos += size }
        }
        copy(command=id,samples=fields)
    }
}

internal enum class Strategy(val title: String, val settings: List<String> = emptyList()) {
    Standard("Default timing"), Count("One response"), Physical("Direct ECU"),
    Adaptive("ATAT2",listOf("ATAT2")), Fixed100("100 ms",listOf("ATAT0","ATST19")),
    Fixed60("60 ms",listOf("ATAT0","ATST0F")), Fixed40("40 ms",listOf("ATAT0","ATST0A"));
    fun setup(ecu: String) = if (this==Physical) listOf("ATSH"+hex(ecu.toInt(16)-8)) else settings
    fun reset() = when {
        this==Physical -> listOf("ATSH7DF")
        settings.isNotEmpty() -> listOf("ATST00","ATAT1")
        else -> emptyList()
    }
}

internal data class Tune(val strategy: Strategy, val costs: Map<String,Int>) {
    val summary get() = strategy.title+" · "+costs.keys.filter { it.length>4 }.joinToString().ifEmpty { "single PIDs" }
    fun encode() = strategy.name+"|"+costs.entries.joinToString(",") { "${it.key}:${it.value}" }
    companion object {
        fun parse(text: String?, available: Set<String>, ecu: String): Tune? = runCatching {
            if (text==null) return null
            val strategy = Strategy.valueOf(text.substringBefore('|'))
            require(strategy!=Strategy.Physical || ecu.length==3)
            val costs = text.substringAfter('|').split(',').associate { part ->
                val cmd = part.substringBefore(':')
                val ms = part.substringAfter(':').toInt()
                require(cmd.matches(Regex("01([0-9A-F]{2}){1,6}")) && members(cmd).distinct().size == members(cmd).size && members(cmd).all { it in available && it in measurements } && ms in 1..5000)
                cmd to ms
            }
            require("010C" in costs)
            Tune(strategy,costs)
        }.getOrNull()
    }
}

// Only settings tested by the parked optimizer are sent. Never replay stored AT text.
// "known" is false while the connected car may not be the chosen one. Its saved settings and evidence stay unused and unchanged.
internal class TuneSession(val pair: Pairing, initial: Tune?, val known: Boolean = true,
                           val timeouts: GroupTimeouts? = null, private val persist: (Tune?)->Unit) {
    val memory = PollMemory()
    init { timeouts?.active(pair)?.let(memory.rejected::addAll) }
    @Volatile var tune = initial
        private set
    fun save(value: Tune?) {
        tune = value
        persist(value)
    }
    fun failed(wire: String) {
        if (!wire.startsWith("01")) return
        val cmd = wire.withoutCount()
        val old = tune
        if (members(cmd).size > 1) {
            // Cheap adapters drop replies at random. Only repeated failures reject a group,
            // for this connection. Keep the verified plan intact.
            val n = (memory.missed[cmd] ?: 0)+1
            memory.missed[cmd] = n
            if (n >= GROUP_FAILURES) memory.rejected += cmd
        } else if (old != null && old.strategy != Strategy.Standard) {
            // A single failing under a timing/addressing override warrants a reset.
            save(null)
        }
    }
    // A missing prompt costs the whole connection, so one is enough to avoid the group.
    fun timedOut(wire: String) {
        val cmd = wire.withoutCount()
        if (!cmd.startsWith("01") || members(cmd).size < 2) return failed(wire)
        memory.rejected += cmd
        timeouts?.add(pair,cmd)
    }
    fun adopt(plan: Tune) {
        memory.verified(plan)
        timeouts?.clear(pair,plan.costs.keys)
        save(plan)
    }
    fun forget() {
        save(null)
        timeouts?.clear(pair)
        memory.restoreDefaults()
    }
}

internal const val GROUP_FAILURES = 3

// Groups that ended a connection without a prompt. Kept only while the app runs, so that
// reconnecting to the same car and scanner does not start with the same request again.
// The first timeout counts for ten minutes. A repeated one counts until it is cleared.
internal class GroupTimeouts(private val now: () -> Long) {
    private class Entry(val count: Int, val at: Long)
    private val entries = mutableMapOf<String,MutableMap<String,Entry>>()
    private fun scope(p: Pairing) = p.key ?: listOf(p.adapterId,p.firmware,p.bus,p.ecu,p.calibration,p.vehicleId).joinToString("|")

    @Synchronized fun add(pair: Pairing, cmd: String) {
        val groups = entries.getOrPut(scope(pair)) { mutableMapOf() }
        groups[cmd] = Entry((groups[cmd]?.count ?: 0)+1,now())
    }
    @Synchronized fun active(pair: Pairing): Set<String> = entries[scope(pair)].orEmpty()
        .filterValues { it.count > 1 || now()-it.at < 600_000 }.keys.toSet()
    @Synchronized fun clear(pair: Pairing, groups: Set<String>? = null) {
        if (groups == null) entries.remove(scope(pair)) else entries[scope(pair)]?.keys?.removeAll(groups)
    }
}

internal fun String.withoutCount() = if (startsWith("01") && length%2 == 1) dropLast(1) else this

// Shared by preview and the trip writer, which take turns owning the socket.
internal class PollMemory {
    val rejected = mutableSetOf<String>()
    // Group failures in a row. A valid reply starts the count again.
    val missed = mutableMapOf<String,Int>()
    val retired = mutableSetOf<String>()
    // Gave no data on earlier trips. Asked once more, alone, on each connection.
    val probe = mutableSetOf<String>()
    val snapshots = mutableMapOf<String,Transaction>()
    val costs = mutableMapOf<String,Double>()
    val failures = mutableMapOf<String,Int>()
    val retry = mutableMapOf<String,Long>()

    fun restore(records: Map<String,Evidence>) {
        for ((cmd,e) in records) {
            if (cmd in measurements && cmd !in criticalPids && e.unsupported) probe += cmd
        }
    }

    // The ECU was silent, for example with the ignition off. What failed meanwhile says nothing about the car.
    fun awake() {
        missed.clear()
        failures.clear()
        retry.clear()
        probe += retired
        retired.clear()
    }

    fun restoreDefaults() {
        rejected.clear()
        awake()
    }

    fun verified(plan: Tune) {
        rejected.removeAll(plan.costs.keys)
        missed.keys.removeAll(plan.costs.keys)
        for (cmd in plan.costs.keys) costs.remove(cmd)
    }
}

internal val criticalPids = listOf("010C","010D","010B")
private val families = listOf(criticalPids, listOf("0111","0104","010E"), listOf("0106","0114","0103"),
    listOf("0105","010F","0142"), listOf("0143","0145","012E"), listOf("011F","0133"),
    listOf("0110","015E","0149"), listOf("0107","010A","0144"))

internal fun groupCommand(ids: List<String>) = "01"+ids.joinToString("") { it.takeLast(2) }

// Only Mode 01, non-static catalogue entries. Never probe a fourth PID here.
internal fun automaticGroups(available: Collection<String>, demand: Set<String>): List<List<String>> {
    val result = families.map { group -> group.filter { it in available } }.filter { it.size >= 2 }
    val unused = available.filter { id -> id.startsWith("01") && id in measurements &&
        id !in snapshotCommands && result.none { id in it } && id !in criticalPids }
    return result + unused.sortedWith(compareBy<String> { it !in demand }
        .thenBy { measurements.getValue(it).intervalMs }).chunked(3).filter { it.size >= 2 }
}

private const val PROBE_MS = 5000L

internal class TunedSchedule @JvmOverloads constructor(
    private val commands: List<String>, private val session: TuneSession?,
    private val memory: PollMemory = session?.memory ?: PollMemory(),
    private val visible: () -> Set<String>
) {
    private var started: Long? = null
    private val last = mutableMapOf<String,Long>()
    private var criticalDue = 0.0
    private var criticalRun = 0
    private var consecutiveFast = 0
    private var fallback: List<String> = emptyList()
    // A group failure counts only if the ECU answers the next request.
    private var suspect: String? = null
    private var nextProbe = 0L

    fun next(now: Long): String? {
        val tune = session?.tune
        if (started == null) started = now
        val shown = visible()
        val waiting = (now-started!!)/1600.0
        val probing = if (now-started!! < PROBE_MS || now < nextProbe) null
            else commands.firstOrNull { it in memory.probe && now >= (memory.retry[it] ?: 0L) }
        val due = commands.associateWith { id ->
            val def = measurements[id] ?: return@associateWith -1.0
            if (id in memory.retired || id in memory.probe && id != probing || id in memory.snapshots || now < (memory.retry[id] ?: 0L))
                return@associateWith -1.0
            val period = def.period(id in shown)
            val elapsed = last[id]?.let { now-it } ?: return@associateWith 1.0+300.0/period+waiting
            when {
                period > 300 && elapsed < period*.85 -> 0.0
                elapsed >= def.expiryMs*.8 -> elapsed.toDouble()/period+5
                else -> elapsed.toDouble()/period
            }
        }
        val eligible = commands.filter { due.getValue(it) >= 0 }
        // One unsupported member would spoil a whole group.
        val proven = eligible.filter { it != probing }
        val options = linkedSetOf<String>()
        if (session != null && tune == null) {
            for (family in automaticGroups(proven,shown)) {
                // Keep the primary triple intact. Split slow groups when only one member is due.
                val useful = family.filter { due.getValue(it)>0 || it in criticalPids }
                for (size in useful.size downTo 2) {
                    val cmd = groupCommand(useful.take(size))
                    if (cmd !in memory.rejected) { options += cmd; break }
                }
            }
        }
        tune?.costs?.keys?.filterTo(options) { it !in memory.rejected && members(it).all(proven::contains) }
        options += eligible
        fun wire(cmd: String) = if (tune?.strategy == Strategy.Count && cmd in tune.costs) cmd+"1" else cmd
        if (fallback.isNotEmpty()) {
            val ids = fallback
            fallback = emptyList()
            for (size in ids.size-1 downTo 1) {
                val cmd = groupCommand(ids.take(size))
                if (cmd in options) return wire(cmd)
            }
        }
        val base = memory.costs["010C"] ?: tune?.costs?.get("010C")?.toDouble() ?: 170.0
        fun cost(cmd: String) = memory.costs[cmd] ?: tune?.costs?.get(cmd)?.toDouble() ?: base
        var best: String? = null
        var score = 0.0
        var primary: String? = null
        var primaryScore = -1.0
        val allCritical = criticalPids.all { it in eligible }
        for (cmd in options) {
            val ids = members(cmd)
            val oldest = ids.maxOf { due.getValue(it) }
            val useful = ids.sumOf { due.getValue(it) }
            val ms = cost(cmd).coerceAtLeast(1.0)
            val value = (oldest*.55 + useful*.45) / ms
            if (allCritical && ids.containsAll(criticalPids) && ms < 3*base) {
                // Prefer a validated extension when it delivers more useful values per ms.
                val benefit = (3.0 + ids.filterNot { it in criticalPids }.sumOf { due.getValue(it).coerceIn(0.0,1.0) }) / ms
                if (benefit > primaryScore) { primaryScore = benefit; primary = cmd }
            }
            if (value > score) { score = value; best = cmd }
        }
        val group = primary
        // On adapters limited to pairs or singles, do not queue background work
        // when another slot would put the oldest critical reading over a second.
        if (group == null && best != null && consecutiveFast < 3) {
            val oldest = criticalPids.filter { it in eligible }.minByOrNull { last[it] ?: Long.MIN_VALUE }
            if (oldest != null && oldest !in members(best)) {
                val age = now - (last[oldest] ?: started!!)
                if (age + cost(best) + cost(oldest) >= 950 && age >= 500) {
                    val urgent = options.filter { oldest in members(it) }
                        .minByOrNull { cost(it) / members(it).count(criticalPids::contains) }
                    if (urgent != null) return wire(urgent)
                }
            }
        }
        if (group != null) {
            val other = best
            val nextCost = other?.let(::cost) ?: base
            val age = now - (criticalPids.mapNotNull(last::get).minOrNull() ?: now)
            // Reserve up to two consecutive slots, then service overdue background work.
            if (criticalRun < 2 && (now+nextCost*.55 >= criticalDue || age+nextCost+cost(group) >= 900))
                return wire(group)
            if (other != null && members(other).any { it in criticalPids }) {
                if (criticalRun < 2) return wire(group)
                val background = options.filter { c -> members(c).none { it in criticalPids } }
                    .maxByOrNull { c -> members(c).sumOf { due.getValue(it) } / cost(c) }
                if (background != null && members(background).any { due.getValue(it)>0 }) return wire(background)
                return wire(group)
            }
        }
        // With only fast signals available, the response can end in the same
        // millisecond that the next decision starts. Zero age is still eligible.
        return (best ?: group ?: options.firstOrNull { cmd ->
            members(cmd).any { it in criticalPids }
        })?.let(::wire)
    }

    fun accept(tx: Transaction) {
        val cmd = tx.command.withoutCount()
        val ids = members(cmd)
        val ms = (tx.endMs-tx.startMs).coerceAtLeast(1).toDouble()
        val average = (memory.costs[cmd] ?: ms)*.8 + ms*.2
        memory.costs[cmd] = average
        if (cmd.startsWith("01")) {
            if (tx.received) suspect?.let { session?.failed(it) }
            suspect = null
        }
        if (!tx.received && ids.size > 1) {
            suspect = cmd
            fallback = ids
            return
        }
        memory.missed.remove(cmd)
        if (cmd in memory.probe) nextProbe = tx.endMs+PROBE_MS
        consecutiveFast = if (ids.any { it in criticalPids }) consecutiveFast+1 else 0
        if (tx.received && ids.containsAll(criticalPids)) {
            criticalRun++
            val period = maxOf(300.0,average*1.45)
            criticalDue = if ("010C" !in last) tx.startMs+period
                else criticalDue.coerceIn(tx.startMs-period,tx.startMs+period) + period
        } else criticalRun = 0
        if (!tx.received && cmd.startsWith("01")) session?.failed(cmd)
        for (id in ids) {
            if (tx.received) {
                last[id]=tx.endMs
                memory.probe.remove(id)
                if (id in snapshotCommands && tx.samples.size == 1) memory.snapshots[id] = tx
                memory.failures.remove(id)
                memory.retry.remove(id)
            } else {
                val n = (memory.failures[id] ?: 0)+1
                memory.failures[id]=n
                val essential = id == "010C" || id == "010D"
                if (!essential && id !in last && (n >= 3 || id in memory.probe) && tx.samples.any { it.quality == "NO DATA" }) {
                    memory.probe.remove(id)
                    memory.retired += id
                }
                val limit = if (essential) 2000L else 60000L
                memory.retry[id] = tx.endMs + (2000L shl (n-1).coerceAtMost(5)).coerceAtMost(limit)
            }
        }
    }
}

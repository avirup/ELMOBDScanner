package com.avirup.elmobdscanner

import java.io.IOException
import java.security.MessageDigest

// Key changes with the actual adapter, firmware, vehicle, ECU, bus or support map.
// A calibration alone can identify thousands of cars. Never persist without a VIN.
internal data class Pairing @JvmOverloads constructor(
    val ecu: String, val key: String?, val vehicleId: String? = null,
    val adapterId: String? = null, val bus: String = "", val calibration: String? = null,
    val firmware: String = ""
) {
    val definitions get() = Definitions.resolve(bus,ecu,calibration)
    companion object {
        fun identify(address: String, firmware: String, protocol: String, maps: Map<String,String>,
                     ask: (String)->String): Pairing? {
            val bus = protocol.trim().uppercase().removePrefix("A")
            if (bus !in listOf("6","7","8","9") || "0100" !in maps) return null
            val payloads = maps.map { (cmd,raw) ->
                val (id,body) = labMessage(raw) ?: return null
                if (body.length != 12 || !body.startsWith("41"+cmd.drop(2))) return null
                id to body
            }
            val ecu = payloads.map { it.first }.distinct().singleOrNull() ?: return null
            if ((ecu.length == 3) != (bus in listOf("6","8"))) return null
            // Header and support-map checks are sufficient for conservative grouping.
            if (address.isBlank()) return Pairing(ecu,null,bus=bus)
            val vin = labMessage(ask("0902"))?.takeIf { it.first == ecu && it.second.startsWith("490201") }
                ?.second?.drop(6)?.chunked(2)?.map { it.toInt(16).toChar() }?.joinToString("")
            val cal = labMessage(ask("0904"))?.takeIf { it.first == ecu && it.second.startsWith("4904") }?.second
            val label = cal?.drop(6)?.chunked(2)?.map { it.toInt(16).toChar() }
                ?.joinToString("")?.trim { it == ' ' || it == '\u0000' }?.takeIf { it.isNotEmpty() && it.all { c -> c in ' '..'~' } }
            fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
                .joinToString("") { hex(it.toInt() and 255) }
            val vehicle = vin?.takeIf { it.matches(Regex("[A-HJ-NPR-Z0-9]{17}")) && it.toSet().size >= 3 }
                ?.let { digest("vehicle|$it") }
            val adapter = address.takeIf { it.isNotBlank() }?.let { digest("adapter|$it") }
            val id = listOf(address,firmware.trim(),bus,payloads,vin,cal).joinToString("|")
            val key = if (vehicle != null && adapter != null && firmware.isNotBlank()) "poll-v1-"+digest(id) else null
            return Pairing(ecu,key,vehicle,adapter,bus,label,firmware.trim())
        }
    }
}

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
internal class TuneSession(val pair: Pairing, initial: Tune?, private val persist: (Tune?)->Unit) {
    val memory = PollMemory()
    @Volatile var tune = initial
        private set
    private var applied = Strategy.Standard
    fun save(value: Tune?) {
        tune = value
        persist(value)
    }
    fun failed(wire: String) {
        if (!wire.startsWith("01")) return
        val cmd = wire.withoutCount()
        val old = tune
        if (members(cmd).size > 1) {
            memory.rejected += cmd
            if (old != null && cmd in old.costs) save(old.copy(costs=old.costs - cmd))
        } else if (old != null && old.strategy != Strategy.Standard) {
            // A single failing under a timing/addressing override warrants a reset.
            save(null)
        }
    }
    // The single socket owner changes mode before handing the link to another task.
    fun configure(active: Boolean, send: (String)->String) {
        val wanted = if (active) tune?.strategy ?: Strategy.Standard else Strategy.Standard
        if (wanted==applied) return
        fun reset() {
            for (cmd in applied.reset()) if (!send(cmd).trim().equals("OK",true))
                throw IOException("Adapter restore failed. Reconnect.")
            applied = Strategy.Standard
        }
        reset()
        applied = wanted
        for (cmd in wanted.setup(pair.ecu)) if (!send(cmd).trim().equals("OK",true)) {
            save(null)
            reset()
            throw IOException("Adapter rejected saved settings. Reconnect for defaults.")
        }
    }
}

internal fun String.withoutCount() = if (startsWith("01") && length%2 == 1) dropLast(1) else this

// Shared by preview and the trip writer, which take turns owning the socket.
internal class PollMemory {
    val rejected = mutableSetOf<String>()
    val retired = mutableSetOf<String>()
    val snapshots = mutableMapOf<String,Transaction>()
    val costs = mutableMapOf<String,Double>()
    val failures = mutableMapOf<String,Int>()
    val retry = mutableMapOf<String,Long>()

    fun restore(records: Map<String,Evidence>) {
        for ((cmd,e) in records) {
            if (cmd in measurements && cmd !in criticalPids && e.unsupported) retired += cmd
            if (cmd.startsWith("01") && members(cmd).size > 1 &&
                e.outcome in setOf("timeout","negative reply","no data","unverified")) rejected += cmd.withoutCount()
        }
    }

    fun verified(plan: Tune) {
        rejected.removeAll(plan.costs.keys)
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

    fun next(now: Long): String? {
        val tune = session?.tune
        if (started == null) started = now
        val shown = visible()
        val waiting = (now-started!!)/1600.0
        val due = commands.associateWith { id ->
            val def = measurements[id] ?: return@associateWith -1.0
            if (id in memory.retired || id in memory.snapshots || now < (memory.retry[id] ?: 0L))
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
        val options = linkedSetOf<String>()
        if (session != null && tune == null) {
            for (family in automaticGroups(eligible,shown)) {
                // Keep the primary triple intact. Split slow groups when only one member is due.
                val useful = family.filter { due.getValue(it)>0 || it in criticalPids }
                for (size in useful.size downTo 2) {
                    val cmd = groupCommand(useful.take(size))
                    if (cmd !in memory.rejected) { options += cmd; break }
                }
            }
        }
        tune?.costs?.keys?.filterTo(options) { it !in memory.rejected && members(it).all(eligible::contains) }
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
        if (!tx.received && ids.size > 1) {
            session?.failed(cmd)
            fallback = ids
            return
        }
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
                if (id in snapshotCommands && tx.samples.size == 1) memory.snapshots[id] = tx
                memory.failures.remove(id)
                memory.retry.remove(id)
            } else {
                val n = (memory.failures[id] ?: 0)+1
                memory.failures[id]=n
                val essential = id == "010C" || id == "010D"
                if (!essential && id !in last && n >= 3 && tx.samples.any { it.quality == "NO DATA" })
                    memory.retired += id
                val limit = if (essential) 2000L else 60000L
                memory.retry[id] = tx.endMs + (2000L shl (n-1).coerceAtMost(5)).coerceAtMost(limit)
            }
        }
    }
}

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
                require(cmd.matches(Regex("01([0-9A-F]{2}){1,6}")) && members(cmd).all { it in available && it in measurements } && ms in 1..5000)
                cmd to ms
            }
            require("010C" in costs)
            Tune(strategy,costs)
        }.getOrNull()
    }
}

// Only settings tested by the parked optimizer are sent. Never replay stored AT text.
internal class TuneSession(val pair: Pairing, initial: Tune?, private val persist: (Tune?)->Unit) {
    @Volatile var tune = initial
        private set
    private var applied = Strategy.Standard
    fun save(value: Tune?) {
        tune = value
        persist(value)
    }
    fun failed(wire: String) {
        val old = tune ?: return
        // With ordinary timing remove just the failed grouping and larger
        // requests. A timing or addressing failure invalidates the whole strategy.
        val size = members(wire).size
        if (old.strategy==Strategy.Standard && size>1) {
            save(old.copy(costs=old.costs.filterKeys { it!=wire && members(it).size<=size }))
        } else save(null)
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

// Schedule by age relative to demand. Charge each group once, and discount
// members that were just sampled. Never extrapolate from size to a new PID list.
internal class TunedSchedule(private val commands: List<String>, private val session: TuneSession?,
                             private val visible: () -> Set<String>) {
    private var started: Long? = null
    private val last = mutableMapOf<String,Long>()
    private val retry = mutableMapOf<String,Long>()
    private val failures = mutableMapOf<String,Int>()
    private val costs = mutableMapOf<String,Double>()
    private val defaults = Tune(Strategy.Standard, emptyMap())
    fun next(now: Long): String? {
        val tune = session?.tune ?: defaults
        if (started==null) started=now
        val waiting = (now-started!!)/1600.0
        val shown = visible()
        val due = commands.associateWith { id ->
            val definition = measurements[id] ?: return@associateWith -1.0
            val period = definition.period(id in shown)
            val age = last[id]?.let { (now-it).toDouble()/period } ?: (1.0+300.0/period+waiting)
            when {
                now < (retry[id] ?: 0L) || (id in snapshotCommands && last.containsKey(id)) -> -1.0
                age < 0.85 && period > 300 -> 0.0
                // Under load give slow signals a chance before their value expires.
                last[id]?.let { now - it >= definition.expiryMs * 0.8 } == true -> age + 5.0
                else -> age
            }
        }
        val base = tune.costs["010C"]?.toDouble() ?: 150.0
        var best: String? = null
        var score = 0.0
        for (cmd in (tune.costs.keys + commands)) {
            val ids = members(cmd)
            if (ids.any { (due[it] ?: -1.0)<0 }) continue
            val ms = costs[cmd] ?: tune.costs[cmd]?.toDouble() ?: base
            // Weight the oldest member most heavily, with a smaller bonus
            // for each additional useful signal in the same response.
            val oldest = ids.maxOf { due.getValue(it) }
            val value = (oldest*.55 + ids.sumOf { due.getValue(it) }*.45) / ms.coerceIn(base*.5,base*3)
            if (value>score) { score=value; best=cmd }
        }
        return best?.let { if (tune.strategy==Strategy.Count && it in tune.costs) it+"1" else it }
    }
    fun accept(tx: Transaction) {
        val cmd = tx.command.let { if (it.length%2==1 && it.startsWith("01")) it.dropLast(1) else it }
        val ms = (tx.endMs-tx.startMs).coerceAtLeast(1).toDouble()
        costs[cmd] = (costs[cmd] ?: ms)*.8 + ms*.2
        if (session?.tune != null && !tx.received && tx.command.startsWith("01") &&
            (tx.command.length>4 || session.tune?.strategy!=Strategy.Standard)) {
            session.failed(tx.command)
            return
        }
        for (id in members(cmd)) {
            if (tx.received) {
                last[id]=tx.endMs
                failures.remove(id)
                retry.remove(id)
            } else {
                val n = (failures[id] ?: 0)+1
                failures[id]=n
                val critical = id == "010C" || id == "010D"
                if (!critical && id !in last && n >= 3 && tx.samples.any { it.quality == "NO DATA" }) {
                    retry[id] = Long.MAX_VALUE
                    continue
                }
                val limit = if (critical) 2000L else 60000L
                retry[id] = tx.endMs + (2000L shl (n-1).coerceAtMost(5)).coerceAtMost(limit)
            }
        }
    }
}

package com.avirup.elmobdscanner

import java.io.IOException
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
    private val skew = Durations()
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
    fun reference(age: Long) { if (age >= 0) skew.add(age) }
    fun add(tx: Transaction) {
        if (start < 0) start = tx.startMs
        end = tx.endMs
        latency.add(end-tx.startMs)
        val ids = members(tx.command)
        val standard = tx.command.startsWith("01")
        if (standard) requested += ids.size
        if (tx.samples.any { it.quality=="Timeout" }) timeouts++
        if (!tx.received || tx.command in activeBlocks && !tx.usableBlock()) { errors++; return }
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
        if (skew.count>0) appendLine("Reference skew · $skew")
    }
}

internal val activeBlocks = listOf("2101","2102","2104","2103","2110","2111","2112")
internal val referenceChoices = listOf("010C","010B","010D","0105","010F","0111","0104","0142","0114","0106","012E","0103")
internal val equivalentPids = listOf("010C","010B","0111","0105","010F")

internal data class ResearchPlan(val blocks: List<String>, val references: List<String>) {
    init {
        require(blocks.isNotEmpty() && blocks.distinct()==blocks && blocks.all { it in activeBlocks })
        require(references.distinct()==references && references.all { it in referenceChoices })
    }
    fun refs(block: String, commands: List<String>) = references.ifEmpty {
        when (block) {
            "2101" -> equivalentPids
            "2102" -> listOf("010C","0114","0106","010D","012E","0103")
            "2104" -> listOf("010C","010B","0142")
            else -> criticalPids + listOf("0104","0111")
        }
    }.filter { it in commands }
}

// Each round sends at most one block after the reference checks pass.
private fun blockReadLimit(refs: List<String>) =
    if (refs.isEmpty()) 0 else maxOf(8,refs.chunked(3).size*4)

internal fun ResearchPlan.parkedScope(targets: List<Int>, ranking: List<RankedBlock>): String {
    val commands = targets.map { "01" + hex(it) }
    val skipped = references - commands.toSet()
    val note = if (skipped.isEmpty()) "" else "Unavailable references · " + skipped.joinToString() + "\n"
    return note + blocks.joinToString("\n") { block ->
        val refs = refs(block,commands)
        if (refs.isEmpty()) "$block · skipped, no supported reference"
        else "$block · up to ${blockReadLimit(refs)} reads · ${refs.joinToString()}" +
            " · " + ranking.firstOrNull { it.candidate.command == block }?.explanation.orEmpty()
    }
}

internal fun Transaction.usableBlock(): Boolean {
    val message = labMessage(raw.removeSuffix(">")) ?: return false
    if (message.first!="7E8" || !message.second.startsWith("61"+command.drop(2))) return false
    val data = message.second.drop(4)
    return data.length == blockSizes[command]?.times(2) &&
        !data.all { it=='0' } && !data.all { it=='F' }
}

private class EndTrial(val reason: String): Exception()

// Bracket every block with the same standard workload. Use one wire transaction
// per group and keep the raw before/after responses under a common trial ID.
internal fun researchTrial(plan: ResearchPlan, pair: Pairing, commands: List<String>,
    stopped: ()->Boolean, progress: (String)->Unit, checkpoint: (String)->Unit,
    skip: (String,String)->Unit, request: (String,String)->Transaction): String {
    require(pair.definitions === Definitions.eon)
    val stats = AcquisitionStats(criticalPids.filter { it in commands })
    val log = StringBuilder()
    var addressed = false
    var lost = false
    var overhead = 0L
    var sameWorkload: Pair<Long,Long>? = null
    val rejected = mutableSetOf<String>()
    val remaining = plan.blocks.toMutableSet()
    for (block in activeBlocks - remaining) skip(block,"not selected")
    for (ref in plan.references - commands.toSet()) skip(ref,"reference unavailable")
    fun send(cmd: String, stage: String): Transaction {
        if (stopped() && stage!="restore") throw EndTrial("Stopped")
        val tx = try { request(cmd,stage) } catch (e: IOException) {
            lost = true
            checkpoint("Interrupted at $cmd · " + e.message + "\n" + log + stats.report())
            throw e
        }
        if (stage=="setup" || stage=="restore") overhead += tx.endMs-tx.startMs
        else stats.add(tx)
        if (cmd.startsWith("01") && tx.received) {
            for (row in tx.logical()) {
                val value = row.samples.firstOrNull()?.value?.toDoubleOrNull()
                if (row.command=="010D" && value!=0.0) throw EndTrial("Speed changed")
                if (row.command=="010C" && (value ?: 0.0)<=0) throw EndTrial("Engine stopped")
            }
        }
        return tx
    }
    fun guard() {
        for (cmd in listOf("010D","010C")) {
            val r = send(cmd,"guard").samples.singleOrNull()
            if (r?.source!=pair.ecu || r.quality!="valid") throw EndTrial("Stationary idle check lost")
        }
    }
    fun reference(ids: List<String>, stage: String): List<Transaction> {
        val cmd = groupCommand(ids)
        if (cmd !in rejected) {
            val tx = send(cmd,stage)
            if (tx.received) return listOf(tx)
            if ("010D" in ids) throw EndTrial("Stationary check lost")
            if (ids.size==1) return emptyList()
            rejected += cmd
            log.appendLine("Rejected $cmd · reducing group size")
        }
        return reference(ids.dropLast(1),stage) + reference(ids.takeLast(1),stage)
    }
    try {
        guard()
        if (send("0904","setup").samples.singleOrNull { it.source==pair.ecu }?.value!=pair.calibration)
            throw EndTrial("ECU calibration changed")
        addressed = true
        if (send("ATSH7E0","setup").samples.singleOrNull()?.value!="OK") throw EndTrial("Address rejected")
        for (block in plan.blocks) {
            val refs = plan.refs(block,commands)
            if (refs.isEmpty()) {
                remaining.remove(block)
                skip(block,"no available references")
                log.appendLine("$block · no available references")
                continue
            }
            val times = Durations()
            val standard = Durations()
            var complete = 0
            var failures = 0
            var attempts = 0
            var pairedCost = 0L
            var missedReferences = 0
            val equivalent = block=="2101" && refs.all { it in equivalentPids }
            val chunks = refs.chunked(3)
            val singles = Durations()
            if (equivalent) repeat(3) {
                guard()
                val run = refs.mapIndexed { index,id ->
                    if (index==3) guard()
                    send(id,"single-control-$block")
                }
                if (run.all { it.received }) singles.add(run.sumOf { it.endMs-it.startMs })
            }
            for (i in 0 until blockReadLimit(refs)) {
                guard()
                val ids = if (equivalent) refs else chunks[i%chunks.size]
                val tag = "trial-$block-$i"
                progress("$block · sample " + (i+1) + " · " + ids.joinToString())
                val before = ids.chunked(3).flatMap { reference(it,"$tag-before") }
                if (before.sumOf { members(it.command).size } != ids.size) {
                    skip(block,"$tag · missing reference")
                    missedReferences++
                    continue
                }
                remaining.remove(block)
                val tx = send(block,"$tag-block")
                attempts++
                times.add(tx.endMs-tx.startMs)
                if (!tx.usableBlock()) {
                    val nrc = labMessage(tx.raw.removeSuffix(">"))?.second
                    if (nrc in setOf("7F2111","7F2112","7F2131") || ++failures>=3) {
                        skip(block,"remaining samples · rejected or failure limit")
                        break
                    }
                    // Only retry within the preflight budget, with fresh guards and references.
                    if (!stopped() && i+1 < blockReadLimit(refs)) Thread.sleep(100L*failures)
                    continue
                }
                failures = 0
                val after = ids.chunked(3).asReversed().flatMap { reference(it,"$tag-after") }
                if (after.sumOf { members(it.command).size } != ids.size) {
                    skip(block,"$tag · missing trailing reference")
                    continue
                }
                val age = maxOf(tx.endMs-before.first().endMs,after.last().endMs-tx.endMs)
                stats.reference(age)
                if (age > 1000) {
                    skip(block,"$tag · stale reference")
                    continue
                }
                complete++
                pairedCost += tx.endMs-tx.startMs
                standard.add((before+after).sumOf { it.endMs-it.startMs }/2)
            }
            remaining.remove(block)
            log.appendLine("$block · $complete synchronized / $attempts reads · $times")
            if (missedReferences>0) log.appendLine("$missedReferences skipped · missing reference")
            log.appendLine("References " + refs.joinToString() + " · " + standard)
            if (equivalent && complete>0) {
                sameWorkload = pairedCost to standard.total
                log.appendLine("Individual control · " + singles.count + "/3 complete · $singles")
                log.appendLine("Same signals · block $pairedCost ms vs standard " + standard.total + " ms before setup")
            }
            else log.appendLine("Research only · no equivalent workload assumed")
            checkpoint(log.toString()+stats.report())
        }
    } catch (e: EndTrial) {
        log.appendLine("Stopped · " + e.reason)
    } finally {
        for (block in remaining) skip(block,"test ended before coverage")
        if (addressed && !lost && send("ATSH7DF","restore").samples.singleOrNull()?.value!="OK")
            throw IOException("Cannot restore functional address. Reconnect.")
    }
    log.appendLine("Setup and restore · $overhead ms")
    sameWorkload?.let { (block,standard) ->
        log.appendLine("2101 including all setup · " + (block+overhead) + " ms vs $standard ms standard")
    }
    return log.append(stats.report()).toString()
}

// Spend spare capacity only after a successful standard sample. Charge a
// reference and a block to the same budget. Phones with slow adapters yield
// research coverage first when a critical update would slip past one second.
internal class ResearchBudget(private val plan: ResearchPlan, private val commands: List<String>) {
    private val critical = criticalPids.filter { it in commands }.ifEmpty { commands.take(1) }
    private val last = mutableMapOf<String,Long>()
    private val costs = mutableMapOf<String,Double>()
    private val due = mutableMapOf<String,Long>()
    private val failures = mutableMapOf<String,Int>()
    private val index = mutableMapOf<String,Int>()
    private var next = 0L
    private var standard = 170.0

    fun observe(tx: Transaction) {
        val ms = (tx.endMs-tx.startMs).coerceAtLeast(1)
        if (tx.command.startsWith("01")) {
            standard = .75*standard + .25*ms
            if (tx.received) for (id in members(tx.command)) last[id]=tx.endMs
        }
    }

    fun slot(now: Long): Pair<String,String?>? {
        if (now<next || !critical.all(last::containsKey)) return null
        val oldest = critical.minOfOrNull { last.getValue(it) } ?: return null
        val block = plan.blocks.filter { (failures[it] ?: 0)<3 && now >= (due[it] ?: 0) &&
            now-oldest+(costs[it] ?: 240.0)+standard<=970 }
            .minByOrNull { due[it] ?: Long.MIN_VALUE } ?: return null
        val options = plan.refs(block,commands)
        val ref = options.getOrNull((index[block] ?: 0) % options.size.coerceAtLeast(1))
        val extra = ref?.takeIf { now-(last[it] ?: -10000L)>250 }
        val cost = costs[block] ?: 240.0
        if (now-oldest+cost+standard*(if (extra==null) 1 else 2)>970) return null
        index[block]=(index[block] ?: 0)+1
        return block to extra
    }

    fun accept(tx: Transaction) {
        val id = tx.command
        val cost = .65*(costs[id] ?: 240.0)+.35*(tx.endMs-tx.startMs)
        costs[id]=cost
        val failuresNow = if (tx.usableBlock()) 0 else (failures[id] ?: 0)+1
        failures[id]=failuresNow
        next = tx.endMs + maxOf(300.0, cost*1.3,standard*2).toLong()
        val period = if (plan.blocks.size==1) 0L else when(id) {
            "2101","2102","2104" -> 900L
            else -> 4500L
        }
        due[id] = tx.endMs + if (failuresNow>0) 3000L*failuresNow else period
    }
}

package com.avirup.elmobdscanner

import java.io.IOException
import java.io.Writer

internal val observedBlocks = setOf("2101", "2102", "2105", "2113", "2114")
// Keep unmapped replies on the legacy hex decoder, separate from known field layouts.
internal val researchBlocks = setOf("2103", "2104", "2110", "2111", "2112")
internal val driveBlocks = observedBlocks + researchBlocks
// Keep 2104 at one third, reserve another third for injection, and rotate every other block.
internal val blockCycle = listOf("2101","2103","2101","2110","2111","2101","2112","2114","2101","2105","2113")
    .flatMap { listOf("2104",it,"2102") }

internal val comparisonRefs = mapOf(
    "2104" to listOf("010B"),
    "2101" to listOf("010C", "010B", "0142", "0105", "010F"),
    "2102" to listOf("0114", "010D", "0106", "012E", "0103"),
    "2105" to listOf("0104"), "2113" to listOf("010E"), "2114" to listOf("0111")
)

internal fun eonFields(cmd: String, bytes: List<Int>): List<Reading> {
    val fields = Definitions.eon.fields.getValue(cmd)
    val samples = mutableListOf<Reading>()
    if (cmd in setOf("2101","2102") && bytes.size != 38)
        return listOf(Reading("Unexpected layout", "7E8", "", "", "Raw only"))
    for (field in fields) {
        val sample = field.decode(bytes,"7E8") ?: continue
        val doubtful = when (cmd) {
            "2101" -> field.bit in setOf(40,48) || (field.bit == 272 && bytes[34] == 0)
            "2102" -> field.bit == 48 && bytes[6] == 255
            "2114" -> true
            else -> false
        }
        samples += if (doubtful) sample.copy(quality="legacy-unverified") else sample
    }
    // Three independent little-endian words. Neither their meaning nor their time scale is confirmed.
    if (cmd == "2102") for (field in Definitions.injectionWords) {
        field.decode(bytes,"7E8")?.let { samples += it.copy(quality="unscaled") }
    }
    return samples
}

internal fun blockData(cmd: String, raw: String): String? {
    if (!cmd.startsWith("21") || cmd.length != 4) return null
    return replyData(raw,"7E8","61"+cmd.drop(2))?.takeIf { it.isNotEmpty() }
}

internal val Transaction.received get() = if (command in driveBlocks)
    blockData(command,raw) != null else samples.any { it.quality == "valid" }

// Wide, lossless byte table plus a timestamped comparison against the most recent
// standard reading. A reference is never interpolated or carried across sessions.
internal class ComparisonLog(private val bytes: Writer, private val pairs: Writer) {
    private val refs = mutableMapOf<String,Transaction>()
    private val links = mapOf(
        "Engine RPM" to "010C", "Intake manifold absolute pressure" to "010B",
        "Engine coolant temperature" to "0105", "Intake air temperature" to "010F",
        "ECU voltage candidate" to "0142", "Oxygen sensor 1 bank 1" to "0114",
        "Vehicle speed, v2" to "010D", "Commanded evaporative purge" to "012E",
        "Barometric pressure" to "0133"
    )
    init {
        bytes.write("response_utc,response_elapsed_ms,stage,command,source,bytes,payload_hex," +
            (0..63).joinToString(",") { "b$it" } + "\n")
        pairs.write("response_utc,block_ms,block,signal,candidate,unit,reference_pid,reference_ms,reference,age_ms,delta,quality\n")
    }
    fun gap() = refs.clear()
    fun add(tx: Transaction, stage: String) {
        val cmd = tx.command
        if (cmd.startsWith("01")) {
            if (tx.samples.any { it.quality == "valid" && it.source == "7E8" }) refs[cmd] = tx
            else refs.remove(cmd)
            return
        }
        val data = blockData(cmd,tx.raw) ?: return
        val payload = data.chunked(2)
        bytes.write("${tx.utc},${tx.endMs},$stage,$cmd,7E8,${payload.size},$data," +
            (0..63).joinToString(",") { payload.getOrNull(it)?.toInt(16)?.toString().orEmpty() } + "\n")
        for (s in tx.samples) {
            val pid = links[s.signal] ?: continue
            if (s.quality != "experimental") continue
            val ref = refs[pid]
            val value = ref?.samples?.firstOrNull { it.source == "7E8" && it.unit == s.unit && it.quality == "valid" }?.value
            val age = ref?.let { tx.endMs - it.endMs }
            val paired = value != null && age != null && age in 0L..2000L
            val delta = if (paired) number(s.value.toDouble() - value!!.toDouble()) else ""
            val state = if (paired) "experimental" else if (value == null) "missing" else "stale"
            pairs.write("${tx.utc},${tx.endMs},$cmd,\"${s.signal}\",${s.value},${s.unit},$pid," +
                "${ref?.endMs ?: ""},${value.orEmpty()},${age ?: ""},$delta,$state\n")
        }
        bytes.flush()
        pairs.flush()
    }
}

// Research uses the same scheduler, isolated from functional-address tuning.
// A weak adapter can drop individual blocks without starving the original schedule.
@JvmOverloads internal fun recordTrip(commands: List<String>, compare: Boolean,
    stopped: () -> Boolean, status: (String) -> Unit, now: () -> Long,
    tuning: TuneSession?, demand: ()->Set<String>, additional: Set<String>,
    memory: PollMemory = tuning?.memory ?: PollMemory(),
    research: ResearchPlan = ResearchPlan(activeBlocks,emptyList()), request: (String,String) -> Transaction) {
    val local = if (compare && tuning!=null) TuneSession(tuning.pair,null) {} else tuning
    val poll = TunedSchedule(commands, local, if (compare && local!=null) local.memory else memory, demand)
    val budget = ResearchBudget(research,commands)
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
        if (compare) status(if (addressed) "Recording · standard + Hyundai" else "Recording · standard only (comparison unavailable)")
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

// One row per command and stage. Multiple decoded fields are one transaction.
internal class CommandSummary {
    private class Counts {
        var total = 0
        var data = 0
        var raw = 0
        var blank = 0
        var rejected = 0
        var noData = 0
        var latency = 0L
        val reasons = linkedSetOf<String>()
    }
    private val counts = linkedMapOf<Pair<String,String>,Counts>()
    fun add(tx: Transaction, stage: String) {
        val c = counts.getOrPut(stage to tx.command) { Counts() }
        c.total++
        c.latency += tx.endMs - tx.startMs
        val quality = tx.samples.map { it.quality }
        when {
            "Blank block" in quality -> c.blank++
            quality.any { it.startsWith("Negative response") } -> c.rejected++
            "NO DATA" in quality || tx.raw.contains("NO DATA") -> c.noData++
            quality.any { it == "valid" || it == "experimental" || it == "unadvertised-valid" } -> c.data++
            quality.any { it in setOf("legacy-unverified","unscaled","unadvertised-unscaled","Raw only") } -> c.raw++
        }
        c.reasons.addAll(quality.filterNot { it in setOf("derived","comparison") })
    }
    fun csv(filtered: Boolean) = buildString {
        appendLine("stage,command,requests,decoded,raw_only,blank,rejected,no_data,other,mean_latency_ms,quality")
        for ((key,c) in counts) {
            val (stage,cmd) = key
            if (filtered && cmd in privateCommands) continue
            val other = c.total-c.data-c.raw-c.blank-c.rejected-c.noData
            appendLine("$stage,$cmd,${c.total},${c.data},${c.raw},${c.blank},${c.rejected},${c.noData},$other," +
                "${c.latency/c.total},\"${c.reasons.joinToString(" | ")}\"")
        }
    }
}

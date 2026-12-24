package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.*
import java.util.Locale
import kotlin.math.abs

// The result of one block in one test. The payload is left out for private reads.
internal class BlockResult(val request: ReadRequest, val send: String, val asked: Int, val answered: Int, val blank: Int,
                           val fits: Boolean, val outcome: String, val medianMs: Long, val payload: String?)

private class EndTest(val reason: String, val complete: Boolean = false, val broken: Boolean = false) : Exception()
private class Refused(val reason: String) : Exception()

// Runs one frozen plan in any mode for any car. It decides the order and stops the test.
// The caller owns the scanner lease and the recording, and restores the scanner settings.
internal class VehicleTestRunner(val plan: FrozenTest) {
    private class Tally(val read: PlannedRead) {
        val times = mutableListOf<Long>()
        val outcomes = linkedMapOf<String,Int>()
        val references = read.references.toMutableList()
        val missed = mutableMapOf<String,Int>()
        val differences = linkedMapOf<String,MutableList<Double>>()
        val shown = linkedMapOf<String,FieldValue>()
        val rejected = linkedMapOf<String,Int>()
        val blockCost = Durations()
        val referenceCost = Durations()
        val skew = Durations()
        var asked = 0
        var answered = 0
        var blank = 0
        var fits = false
        var failures = 0
        var synchronized = 0
        var retryAt = 0L
        var first = 0L
        var last = 0L
        var previous: String? = null
        var closed: String? = null
        fun reject(why: String) { rejected[why] = (rejected[why] ?: 0) + 1 }
    }
    private val tallies = plan.reads.map(::Tally)
    private val active get() = tallies.filter { it.closed == null }
    private val protocol = plan.identity.bus
    private val ecu = plan.identity.ecu
    private val home = plan.address.home
    private val standard = AcquisitionStats(criticalPids.filter { it in plan.standard })
    private val sent = linkedMapOf<String,Int>()
    private val rejectedGroups = mutableSetOf<String>()
    private val badModules = mutableMapOf<Module,String>()
    private var asking: Tally? = null
    private var reply: BlockReply? = null
    private var current: Module? = null
    private var begun = 0L
    private var ended = 0L
    private var blockTime = 0L
    private var standardOnly = ""
    var log: BlockLog? = null
    var complete = false
        private set
    // True when the test ended because of the car or the scanner, not because of the plan.
    var broken = false
        private set
    var headline = "Interrupted"
        private set
    val passed get() = plan.check && complete

    private lateinit var stopped: () -> Boolean
    private lateinit var now: () -> Long
    private lateinit var status: (String) -> Unit
    private lateinit var request: (String,String) -> Transaction

    val blockRequest get() = asking != null
    val privateRequest get() = asking?.read?.request?.private == true

    // Called by the recording pipeline for every reply, before it is stored.
    fun decode(wire: String, raw: String): List<Reading> {
        val tally = asking
        if (tally != null) {
            val r = tally.read.request
            return plan.file.reply(protocol,r,raw,tally.previous).also { reply = it }.readings(r)
        }
        if (wire.startsWith("AT")) return diagnosticReadings(wire,raw)
        if (wire == "0904") return listOf(calibrationOf(protocol,raw,ecu)?.let { Reading("Calibration ID",ecu,it,"") }
            ?: Reading("Calibration ID","Unknown","","","Unavailable or incomplete"))
        if (wire == "0100") return listOf(supportMap(raw)?.let { Reading("PID support",ecu,it,"") }
            ?: Reading("PID support","Unknown","","","Unavailable or incomplete"))
        val rows = if (plan.can) decodeCan(wire,raw,ecu,true) else readings(wire,raw)
        // A reading from another ECU is never used as a reference.
        return if (rows.all { it.source == ecu || it.quality != "valid" }) rows
            else listOf(Reading(wire,"Unknown","","","Wrong ECU"))
    }

    fun attempt(stage: String, tx: Transaction): Attempt? {
        if (tx.command.startsWith("AT")) return null
        val tally = asking
        val label = if (tally != null) reply?.takeIf { tx.raw.isNotEmpty() }?.outcome else null
        val send = tally?.read?.module?.takeIf { it != home }?.send
        return Attempt(stage,if (send == null) tx.command else "$send.${tx.command}",
            if (tally != null) reply?.source else tx.samples.firstOrNull { it.quality == "valid" }?.source,
            tx.utc.toEpochMilli(),(tx.endMs-tx.startMs).coerceAtLeast(0),
            label ?: if (tx.received) Reply.VALID.name else if (tx.raw.isEmpty()) when (tx.samples.firstOrNull()?.quality) {
                "Interrupted" -> Reply.INTERRUPTED.name
                "Disconnected" -> Reply.DISCONNECTED.name
                else -> Reply.TIMEOUT.name
            } else (adapterError(tx.raw) ?: Reply.MALFORMED).name)
    }

    private fun supportMap(raw: String): String? {
        val (source,body) = ecuMessage(protocol,raw,ecu) ?: return null
        return body.drop(4).takeIf { source == ecu && body.length == 12 && body.startsWith("4100") }
    }

    private fun send(wire: String, stage: String): Transaction {
        if (stopped()) throw EndTest(when {
            plan.drive -> "Drive saved"
            plan.mode == TestMode.Markers -> "Parked recording saved"
            else -> "Stopped by you"
        },complete = plan.mode == TestMode.Markers || plan.drive)
        if (!plan.drive && now() - begun >= plan.limitMs) throw EndTest(
            "Time limit of ${plan.limitMs / 60_000} min reached",complete = plan.mode == TestMode.Markers)
        check(wire in plan.wires) { "Request outside the confirmed test" }
        sent[wire] = (sent[wire] ?: 0) + 1
        return request(wire,stage)
    }

    private fun setting(wire: String) {
        if (send(wire,"setup").raw.removeSuffix(">").trim().uppercase() != "OK") throw Refused("the scanner refused $wire")
    }

    // Null selects the header used after discovery.
    private fun select(next: Module?) {
        if (current == next) return
        current?.let { plan.address.leave(it).forEach(::setting) }
        current = null
        if (next == null) plan.address.broadcast?.let(::setting) else {
            // Set first, so leaving undoes a setup that was refused half way.
            current = next
            plan.address.enter(next).forEach(::setting)
        }
    }
    private fun goHome() = try { select(home) } catch (e: Refused) {
        throw EndTest("Stopped · ${e.reason}",broken = true)
    }

    // Fresh replies just before the first manufacturer request. Null means everything still matches.
    // Only a missing reply is asked again. A different one is final.
    private fun mismatch(): String? {
        var problem: String? = MISSING
        repeat(TestLimits.FAILURES) { if (problem == MISSING) problem = difference() }
        return if (problem == MISSING) "The car did not identify itself again" else problem
    }
    private fun difference(): String? {
        if (send("ATDPN","match").raw.removeSuffix(">").trim().uppercase().removePrefix("A") != protocol) return "The protocol has changed"
        val map = supportMap(send("0100","match").raw) ?: return MISSING
        val expected = plan.match.pages.firstOrNull { it.base == 0 && it.responder == ecu }?.bits
        if (map.toLong(16) != expected) return "The supported readings have changed"
        val found = calibrationOf(protocol,send("0904","match").raw,ecu)
        val known = plan.identity.calibration
        return when {
            found == known -> null
            found == null -> MISSING
            else -> "The software version has changed"
        }
    }

    private fun parked() {
        goHome()
        val speed = send("010D","guard").samples.singleOrNull()
        if (speed?.source != ecu || speed.quality != "valid") throw EndTest("Stopped · vehicle speed unavailable",broken = true)
        if (speed.value.toDoubleOrNull() != 0.0) throw EndTest("Stopped · vehicle moving",broken = true)
    }

    private fun close(tally: Tally, why: String) { tally.closed = why }

    // Null when the block could not be asked.
    private fun read(tally: Tally, stage: String): Pair<Transaction,BlockReply>? {
        val module = tally.read.module
        badModules[module]?.let { close(tally,it); return null }
        try { select(module) } catch (e: Refused) {
            if (module == home) throw EndTest("Stopped · ${e.reason}",broken = true)
            badModules[module] = e.reason
            close(tally,e.reason)
            goHome()
            return null
        }
        reply = null
        asking = tally
        val tx = try { send(tally.read.request.read,stage) } finally { asking = null }
        val result = requireNotNull(reply)
        val ms = tx.endMs - tx.startMs
        blockTime += ms
        tally.asked++
        tally.times += ms
        tally.blockCost.add(ms)
        if (tally.first == 0L) tally.first = tx.startMs
        tally.last = tx.endMs
        val label = if (result.detail.isEmpty()) "answered" else result.text
        tally.outcomes[label] = (tally.outcomes[label] ?: 0) + 1
        if (result.fits) {
            tally.fits = true
            tally.failures = 0
            if (result.kind == Reply.FILLER) tally.blank++ else tally.answered++
            tally.previous = result.payload
            result.values.forEach { tally.shown[it.label] = it }
            if (!tally.read.request.private) log?.block(tx,stage,result)
        } else {
            tally.failures++
            if (result.kind == Reply.UNSUPPORTED) close(tally,"the ECU does not support it")
            // The late answer could be mistaken for the reply to the next request.
            if (result.kind == Reply.TEMPORARY && result.detail.endsWith("78")) {
                if (!plan.drive) throw EndTest("Stopped · the ECU asked for more time at ${tx.command}",broken = true)
                standardOnly = "from ${tx.command} on, because the ECU asked for more time"
                status("Recording · standard readings only")
            }
            if (!plan.drive && result.kind == Reply.UNAVAILABLE)
                throw EndTest("Stopped · scanner reported ${result.detail} at ${tx.command}",broken = true)
        }
        return tx to result
    }

    private class Reference(val at: Long, val value: Double?)

    private fun ask(wire: String, stage: String): Transaction = send(wire,stage).also { tx ->
        standard.add(tx)
        if (!plan.drive && tx.received && tx.logical().any { it.command == "010D" &&
                it.samples.firstOrNull()?.value?.toDoubleOrNull() != 0.0 }) throw EndTest("Stopped · vehicle moving",broken = true)
    }

    // Up to three readings in one request on CAN. A rejected group is read one by one from then on.
    private fun references(tally: Tally, ids: List<String>, stage: String): Pair<Map<String,Reference>,Long> {
        val found = mutableMapOf<String,Reference>()
        var cost = 0L
        fun take(wire: String): Boolean {
            val tx = ask(wire,stage)
            cost += tx.endMs - tx.startMs
            if (tx.received) for (part in tx.logical())
                found[part.command] = Reference(tx.endMs,part.samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull())
            return tx.received
        }
        val group = groupCommand(ids)
        val grouped = plan.can && ids.size > 1 && group in plan.wires && group !in rejectedGroups
        if (!grouped || !take(group)) {
            if (grouped) rejectedGroups += group
            for (id in ids) if (take(id)) tally.missed.remove(id) else {
                val n = (tally.missed[id] ?: 0) + 1
                tally.missed[id] = n
                if (n == TestLimits.FAILURES) {
                    tally.references.remove(id)
                    tally.reject("$id stopped answering")
                }
            }
        }
        return found to cost
    }

    private fun pair(tx: Transaction, tally: Tally, values: List<FieldValue>, pid: String, reference: Reference, usable: Boolean) {
        val meaning = measurements[pid]?.id ?: return
        val value = reference.value ?: return
        for (v in values) if (v.field.meaning == meaning && v.state == ValueState.Good) {
            log?.pair(tx,v,pid,reference.at,value,usable)
            if (usable) tally.differences.getOrPut(v.label) { mutableListOf() } += abs(v.number!! - value)
        }
    }

    fun run(stopped: () -> Boolean, now: () -> Long, status: (String) -> Unit, request: (String,String) -> Transaction) {
        this.stopped = stopped
        this.now = now
        this.status = status
        this.request = request
        begun = now()
        ended = begun
        try {
            if (plan.drive) drive() else {
                status("Checking the car")
                mismatch()?.let { throw EndTest("Not started · $it") }
                parked()
                when {
                    plan.check -> check()
                    plan.mode == TestMode.Once -> once()
                    plan.mode == TestMode.Compare -> compare()
                    else -> markers()
                }
            }
        } catch (e: EndTest) {
            headline = e.reason
            complete = e.complete
            broken = e.broken
        } finally { ended = now() }
    }

    private fun answered() = "${tallies.count { it.fits }} of ${tallies.size} blocks answered"

    private fun check() {
        val tally = tallies.single()
        repeat(TestLimits.FAILURES) {
            if (it > 0) parked()
            status("Checking " + tally.read.label)
            val result = read(tally,"check")?.second ?: throw EndTest("Check failed · ${tally.closed}")
            if (result.fits) {
                headline = "Check passed · ${tally.read.request.read} has the expected address and length"
                complete = true
                return
            }
            // Only a missing or busy reply is worth another try.
            if (result.kind != Reply.NO_DATA && result.kind != Reply.BUSY && result.kind != Reply.TEMPORARY)
                throw EndTest("Check failed · ${tally.read.request.read} · ${result.text}")
        }
        throw EndTest("Check failed · ${tally.read.request.read} · no answer")
    }

    // One pass in file order with no retries. A second pass runs only if the plan repeats.
    private fun once() {
        repeat(plan.repeat) { pass ->
            for ((module,reads) in active.groupBy { it.read.module })
                for (batch in reads.chunked(if (module == home) 1 else TestLimits.MODULE_BATCH)) {
                    parked()
                    for (tally in batch) {
                        status(tally.read.label + if (plan.repeat > 1) " · round ${pass + 1} of ${plan.repeat}" else "")
                        read(tally,"once")
                    }
                }
        }
        headline = "Finished · " + answered()
        complete = true
    }

    // Standard readings just before and after each block. Rounds repeat over all blocks,
    // so a slow scanner covers every block before it takes extra samples.
    private fun compare() {
        repeat(plan.repeat) { pass ->
            for (tally in active) for (i in 0 until tally.read.samples) {
                if (tally.closed != null) break
                val groups = tally.references.chunked(3)
                if (groups.isEmpty()) { close(tally,"no standard reading answered"); break }
                val ids = groups[(pass * tally.read.samples + i) % groups.size]
                status("${tally.read.label} · sample ${pass * tally.read.samples + i + 1} of ${tally.read.samples * plan.repeat}")
                parked()
                val (before,cost) = references(tally,ids,"before")
                if (before.isEmpty()) { tally.reject("standard reading missing"); continue }
                val (tx,result) = read(tally,"block") ?: break
                if (!result.fits) {
                    if (tally.failures >= TestLimits.FAILURES) close(tally,"no usable answer ${tally.failures} times in a row")
                    continue
                }
                goHome()
                val (after,_) = references(tally,ids,"after")
                var good = false
                for (id in ids) {
                    val a = before[id]
                    val b = after[id]
                    if (a == null || b == null) { tally.reject("standard reading missing"); continue }
                    val age = maxOf(tx.endMs - a.at,b.at - tx.endMs)
                    tally.skew.add(age)
                    val usable = age <= TestLimits.SKEW_MS
                    if (!usable) tally.reject("standard reading too old") else good = true
                    pair(tx,tally,result.values,id,if (tx.endMs - a.at <= b.at - tx.endMs) a else b,usable)
                }
                if (good) {
                    tally.synchronized++
                    tally.referenceCost.add(cost)
                }
            }
        }
        headline = "Finished · " + answered()
        complete = true
    }

    private fun markers() {
        var round = 0
        while (true) {
            val tally = active.takeIf { it.isNotEmpty() }?.let { it[round % it.size] }
                ?: throw EndTest("Stopped · no block answers any more")
            parked()
            status("Recording · " + tally.read.label)
            val groups = tally.references.chunked(3)
            val before = if (groups.isEmpty()) emptyMap() else references(tally,groups[(round / tallies.size) % groups.size],"parked").first
            val result = read(tally,"block")
            if (result != null) near(result,tally,before)
            if (tally.failures >= TestLimits.FAILURES && tally.closed == null)
                close(tally,"no usable answer ${tally.failures} times in a row")
            round++
        }
    }

    private fun near(result: Pair<Transaction,BlockReply>, tally: Tally, values: Map<String,Reference>) {
        val (tx,answer) = result
        for (id in tally.read.references) values[id]?.let { pair(tx,tally,answer.values,id,it,tx.endMs - it.at <= TestLimits.SKEW_MS) }
    }

    // Standard readings come first and never depend on the file. After one pass over the blocks,
    // a block gets at most one request in three and one third of the time.
    private fun drive() {
        val schedule = DiagnosticSchedule(plan.standard,plan.can)
        status("Checking the car")
        standardOnly = mismatch() ?: ""
        if (standardOnly.isEmpty()) try { select(home) } catch (e: Refused) {
            standardOnly = e.reason
            current = null
            plan.address.broadcast?.let(::setting)
        }
        if (standardOnly.isNotEmpty()) {
            status("Recording · standard readings only")
        } else status("Recording · standard readings and blocks")
        val latest = mutableMapOf<String,Reference>()
        fun ordinary(wire: String): Long {
            val tx = ask(wire,"live")
            schedule.accept(tx)
            if (tx.received) for (part in tx.logical())
                latest[part.command] = Reference(tx.endMs,part.samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull())
            return tx.endMs - tx.startMs
        }
        var next = 0
        var firstPass = true
        var slots = 0
        var spent = 0L
        var owed = 0L
        while (true) {
            val wire = schedule.next(now())
            if (wire == null) {
                if (stopped()) throw EndTest("Drive saved",complete = true)
                Thread.sleep(50)
            } else {
                spent += ordinary(wire)
                slots++
            }
            if (standardOnly.isNotEmpty()) continue
            if (!firstPass && (slots < 2 || spent < owed)) continue
            val index = tallies.indices.map { (next + it) % tallies.size }
                .firstOrNull { tallies[it].closed == null && now() >= tallies[it].retryAt } ?: continue
            val tally = tallies[index]
            if (index < next || index == tallies.lastIndex) firstPass = false
            next = (index + 1) % tallies.size
            tally.references.takeIf { it.isNotEmpty() }?.let { ids ->
                val id = ids[tally.asked % ids.size]
                if (now() - (latest[id]?.at ?: -1000L) > 300) ordinary(id)
            }
            val from = now()
            read(tally,"block")?.let { near(it,tally,latest) }
            if (tally.failures >= TestLimits.FAILURES)
                tally.retryAt = now() + 30_000L * (tally.failures - TestLimits.FAILURES + 1).coerceAtMost(10)
            goHome()
            owed = (now() - from) * 2
            spent = 0
            slots = 0
        }
    }

    fun interrupted(reason: String) {
        headline = reason
        complete = false
        broken = true
    }

    fun results(): List<BlockResult> = tallies.filter { it.asked > 0 }.map { t ->
        BlockResult(t.read.request,t.read.module.send,t.asked,t.answered,t.blank,t.fits,
            t.outcomes.entries.joinToString { "${it.key} ×${it.value}" },t.times.sorted()[t.times.size / 2],
            t.previous.takeUnless { t.read.request.private })
    }

    private fun Double.short() = "%.2f".format(Locale.US,this)
    fun report() = buildString {
        appendLine(headline)
        appendLine("${plan.title} · ${plan.mode.label} · ${plan.file.name} · ${plan.file.tag}")
        appendLine("Match · ${plan.levelText} · protocol $protocol · ECU $ecu")
        if (standardOnly.isNotEmpty()) appendLine("Standard readings only · $standardOnly")
        appendLine("Block meanings are experimental. A missing answer does not prove that a feature is absent.")
        for (t in tallies) {
            val r = t.read.request
            appendLine("\n${t.read.label}" + if (t.read.module == home) "" else " · ${t.read.module.name}")
            if (t.asked == 0) { appendLine("Not read · " + (t.closed ?: "test ended first")); continue }
            appendLine("${t.answered + t.blank} of ${t.asked} answered" + (if (t.blank > 0) " · ${t.blank} blank" else "") + " · ${t.blockCost}")
            t.outcomes.filterKeys { it != "answered" }.forEach { (what,n) -> appendLine("$what · $n") }
            t.closed?.let { appendLine("Stopped reading · $it") }
            if (t.asked > 1 && t.last > t.first) appendLine("${(t.asked * 1000.0 / (t.last - t.first)).short()} requests per second")
            if (r.private) appendLine("Private · see the main CSV")
            else for (v in t.shown.values.filter { it.state != ValueState.NotApplicable }.take(MAX_SHOWN))
                appendLine("${v.label} · " + if (v.shown.isEmpty()) v.state.quality else "${v.shown} ${v.field.unit}".trim() +
                    if (v.state == ValueState.Good) "" else " [${v.state.quality}]")
            if (t.shown.size > MAX_SHOWN) appendLine("${t.shown.size - MAX_SHOWN} more in the main CSV")
            if (plan.mode == TestMode.Compare) {
                appendLine("${t.synchronized} samples with standard readings within ${TestLimits.SKEW_MS / 1000} s" +
                    if (t.skew.count > 0) " · time apart ${t.skew}" else "")
                if (t.referenceCost.count > 0) appendLine("Standard readings beside it · ${t.referenceCost}")
            }
            for ((label,all) in t.differences) all.sorted().let {
                appendLine("$label · ${it.size} pairs · difference median ${it[it.size/2].short()}, largest ${it.last().short()}")
            }
            t.rejected.forEach { (why,n) -> appendLine("Not compared · $why · $n") }
        }
        if (plan.skipped.isNotEmpty()) {
            appendLine("\nSkipped before the start")
            plan.skipped.forEach { appendLine("${it.label} · ${it.reason}") }
        }
        if (rejectedGroups.isNotEmpty()) appendLine("\nRead one by one after a failed group · " + rejectedGroups.joinToString())
        appendLine("\nTiming")
        appendLine("${sent.values.sum()} requests in ${((ended - begun).coerceAtLeast(0) / 1000.0).short()} s · blocks ${(blockTime / 1000.0).short()} s")
        if (plan.mode != TestMode.Once && !plan.check) standard.report().lineSequence().take(if (plan.drive) 3 else 2).forEach { appendLine(it) }
        appendLine("Requests sent · " + sent.entries.joinToString { "${it.key} ×${it.value}" })
        appendLine("Polling settings were not changed.")
    }

    private companion object {
        const val MISSING = "missing"
        const val MAX_SHOWN = 40
    }
}

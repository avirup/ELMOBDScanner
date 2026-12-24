package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.*
import java.io.IOException
import java.util.Locale
import kotlin.math.ceil

internal const val MIXED_SECONDS = 70

internal enum class LabTest(val title: String, val detail: String) {
    Count("Expected response count", "Compare 010C with 010C1. Only one confirmed responder."),
    Group("Multiple PIDs", "Compare individual requests with groups of 2 and 3. Also test 010C0D1 when both options are enabled."),
    Trim("Slow and one-time readings", "Compare Fuel weights with one-time snapshots, slower background polling and pruning after initial probes."),
    Schedule("Latency-aware scheduling", "Compare Fuel weights with deadlines based on age and measured request time."),
    Blocks("Manufacturer blocks", "Needs a matching vehicle file. Time up to three of its blocks and include all of them in the scheduler comparisons."),
    Timing("Adapter timing", "ATAT1 / ATAT2 and fixed 100, 60 and 40 ms waits. Restore defaults after testing."),
    Six("Six PIDs only", "Separate trial after the RPM baseline. Some adapters stop responding. Selecting this clears the other tests.")
}

private val Transaction.goodLab get() = samples.isNotEmpty() && samples.all { it.quality in listOf("valid","unscaled") }
private val priority = listOf("010C","010D","010B","0111","0105","010F")
private val slow = mapOf("0133" to 60000L,"011F" to 30000L,"0101" to 30000L,
    "0105" to 5000L,"010F" to 10000L,"012E" to 15000L,"0143" to 10000L,"0145" to 10000L)
private val periods = mapOf("010C" to 350L,"010D" to 500L,"010B" to 500L,"0111" to 1000L,
    "0142" to 2000L,"0104" to 2000L,"0106" to 3000L,"0103" to 4000L)
private const val BLOCK_PERIOD = 2500L
private val String.isBlock get() = !startsWith("01") && !startsWith("AT")
private const val BLANK = "Blank block"
private fun inactive(tx: Transaction) = tx.command.isBlock && tx.samples.singleOrNull()?.quality == BLANK

// Blocks of the matched file that a polling test may time. Fixed before the test starts.
// Only the main ECU, only reads of known length, and nothing that can identify the car.
internal class LabBlocks private constructor(val file: VehicleFile, val match: VehicleMatch, private val identity: Pairing,
                                             val reads: List<ReadRequest>, private val address: Addressing) {
    val commands = reads.map { it.read }
    val timed = commands.take(3)
    val enter = address.enter(address.home!!)
    val leave = address.leave(address.home!!) + listOfNotNull(address.broadcast)
    private val previous = mutableMapOf<String,String>()

    // The car answers exactly as it did when it was matched.
    fun matches(protocol: String?, support: Transaction, label: Transaction): Boolean {
        val map = ecuMessage(identity.bus,support.raw,identity.ecu)?.takeIf { it.first == identity.ecu && it.second.length == 12 }?.second?.drop(4)
        return protocol?.uppercase()?.removePrefix("A") == identity.bus &&
            map?.toLongOrNull(16) == match.pages.firstOrNull { it.base == 0 && it.responder == identity.ecu }?.bits &&
            calibrationOf(identity.bus,label.raw,identity.ecu) == identity.calibration
    }
    fun decode(command: String, raw: String): List<Reading>? {
        val request = reads.find { it.read == command } ?: return null
        val reply = file.reply(identity.bus,request,raw,previous[command])
        reply.payload?.let { previous[command] = it }
        return listOf(if (reply.answered) Reading("Payload",reply.source!!,reply.payload!!,"hex","unscaled")
            else Reading(request.name,reply.source ?: "Unknown","","",if (reply.kind == Reply.FILLER) BLANK else reply.detail))
    }
    fun encode() = file.tag + " " + digest(file.json).take(16) + " " + commands.joinToString("+")
    fun sends() = reads.joinToString("\n") { it.read + " · " + it.name } + "\nRepeated for the length of the timing tests"

    companion object {
        // Null when the file may not send anything to this car yet.
        fun of(vehicle: TestVehicle?): LabBlocks? {
            val identity = vehicle?.match?.known ?: return null
            if (vehicle.file.draft || vehicle.level == MatchLevel.Confirm && !vehicle.checked) return null
            val home = vehicle.file.modules.find { it.reply == identity.ecu } ?: return null
            val address = Addressing(identity.bus,home)
            if (address.problem(home) != null) return null
            val reads = vehicle.file.requests.filter { it.module == home.id && !it.private && it.length != null &&
                (vehicle.level == MatchLevel.Exact || it.id in vehicle.passed) }
            return if (reads.isEmpty()) null else LabBlocks(vehicle.file,vehicle.match,identity,reads,address)
        }
    }
}

// Schedule only the benchmark. Never infer unsupported from a steady speed or a zero sensor.
internal class LabSchedule(private val commands: List<String>, private val cycle: List<String>,
                           private val trim: Boolean, private val deadline: Boolean) {
    private val poll = BenchmarkPolling(commands)
    private val all = (commands + cycle).distinct()
    private val last = mutableMapOf<String,Long>()
    private val cost = mutableMapOf<String,Double>()
    private val failures = mutableMapOf<String,Int>()
    val retired = linkedSetOf<String>()
    private var turns = 0
    private var blockIndex = 0
    private fun allowed(cmd: String, now: Long): Boolean {
        if (cmd in retired) return false
        val previous = last[cmd] ?: return true
        val n = failures.getOrDefault(cmd,0)
        if (n > 0) return now-previous >= (2000L shl (n-1).coerceAtMost(4))
        return cmd !in snapshotCommands && (!trim || now-previous >= slow.getOrDefault(cmd,0L))
    }
    fun next(now: Long): String {
        if (!deadline) {
            if (cycle.isNotEmpty() && ++turns % 5 == 0) {
                val id = cycle[blockIndex++ % cycle.size]
                if (allowed(id,now)) return id
            }
            return poll.next(now) { allowed(it,now) } ?: "010D"
        }
        // Stagger first reads to avoid a long start-up pause on the fast channels.
        if (turns++ % 3 == 0) all.firstOrNull { it !in last }?.let { return it }
        return all.filter { allowed(it,now) }.maxByOrNull { id ->
            val period = slow[id] ?: periods[id] ?: if (id.isBlock) BLOCK_PERIOD else 8000L
            val latency = cost[id] ?: if (id.isBlock) 230.0 else 145.0
            val age = last[id]?.let { now-it } ?: period
            (age + latency) / period / kotlin.math.sqrt(latency)
        } ?: "010D"
    }
    fun accept(tx: Transaction) {
        val c = tx.command
        if (c in commands) poll.accept(tx)
        last[c] = tx.endMs
        val ms = (tx.endMs-tx.startMs).coerceAtLeast(1).toDouble()
        cost[c] = .75*(cost[c] ?: ms) + .25*ms
        val n = if (tx.goodLab) 0 else failures.getOrDefault(c,0)+1
        failures[c] = n
        if (trim && (inactive(tx) || (n >= 3 && c !in listOf("010D","010C")))) retired.add(c)
    }
}

private fun rate(value: Double) = "%.2f".format(Locale.US,value)

private class LabStats(private val name: String, private val start: Long) {
    private val times = mutableListOf<Long>()
    private val errors = mutableMapOf<String,Int>()
    private val attempts = sortedMapOf<String,Int>()
    private val updates = mutableMapOf<String,MutableList<Long>>()
    private var valid = 0
    private var fields = 0
    var streak = 0
    fun add(tx: Transaction) {
        attempts[tx.command] = attempts.getOrDefault(tx.command,0)+1
        times.add(tx.endMs-tx.startMs)
        if (!tx.goodLab) {
            val key = tx.samples.firstOrNull()?.quality ?: "Empty"
            errors[key] = errors.getOrDefault(key,0)+1
            streak++
            return
        }
        streak = 0
        valid++
        // Raw blocks have a transaction rate but no validated Mode 01 fields.
        val ids = if (tx.command.isBlock) listOf(tx.command) else
            tx.command.drop(2).chunked(2).filter { it.length == 2 }.map { "01$it" }.also { fields += it.size }
        for (id in ids) updates.getOrPut(id) { mutableListOf() }.add(tx.endMs)
    }
    fun summary(end: Long, note: String): String = buildString {
        val seconds = (end-start).coerceAtLeast(1)/1000.0
        appendLine("$name · ${rate(seconds)} s$note")
        appendLine("$valid/${times.size} valid · ${rate(valid/seconds)} requests/s · ${rate(fields/seconds)} PIDs/s")
        if (times.isNotEmpty()) {
            times.sort()
            appendLine("Latency ms · mean ${rate(times.average())} · p95 ${times[ceil(.95*times.size).toInt()-1]} · max ${times.last()}")
        }
        if (errors.isNotEmpty()) appendLine(errors.entries.joinToString { "${it.key} × ${it.value}" })
        if (attempts.size > 1) appendLine("Requests · " + attempts.entries.joinToString { "${it.key} × ${it.value}" })
        val focus = listOf("010C","010D","010B","0111","0133")
        for (id in focus + updates.keys.filter { it.isBlock }) updates[id]?.let { stamps ->
            val gap = stamps.zipWithNext { a,b -> b-a }.maxOrNull()
            appendLine("$id · ${rate(stamps.size/seconds)} Hz · max gap ${gap?.let { "$it ms" } ?: "—"}")
        }
    }.trimEnd()
}

private class Halt(val reason: String): RuntimeException()

internal class PollingLab(private val tests: Set<LabTest>, val blocks: LabBlocks? = null, private val seconds: Int = 8) {
    private var source: String? = null
    var save: (String) -> Unit = {}
    fun decode(command: String, raw: String) = blocks?.decode(command,raw) ?: labDecode(command,raw,source)
    fun run(commands: List<String>, stopped: () -> Boolean, progress: (String) -> Unit,
            now: () -> Long, request: (String,String,Long) -> Transaction): String {
        val report = mutableListOf<String>()
        var header = false
        var timing = false
        var lost = false
        var guardAt = 0L
        fun send(cmd: String, stage: String): Transaction {
            try {
                return request(cmd,stage,Long.MAX_VALUE)
            } catch (e: IOException) {
                lost = true
                throw e
            }
        }
        fun checkStop() { if (stopped()) throw Halt("Stopped by user") }
        fun ask(cmd: String, stage: String = "check"): Transaction {
            checkStop()
            return send(cmd,stage)
        }
        fun setting(cmd: String) = ask(cmd,"settings").samples.singleOrNull()?.value == "OK"
        fun restore() {
            if (lost) return
            fun reset(cmd: String) {
                if (send(cmd,"restore").samples.singleOrNull()?.value != "OK")
                    throw IOException("Restore failed at $cmd. Reconnect and rediscover.")
            }
            if (timing) {
                reset("ATST00")
                reset("ATAT1")
                timing = false
            }
            if (header) { blocks!!.leave.forEach(::reset); header = false }
        }
        fun parked() {
            if (!ask("010D","stationary").stationary()) throw Halt("Stopped · moving or speed unavailable")
            guardAt = now()
        }
        fun stage(name: String, label: String, cmds: List<String>, plan: LabSchedule? = null): Boolean {
            checkStop()
            if (cmds.any { it.startsWith("01") && it.drop(2).chunked(2).any { p -> p.length==2 && "01$p" !in commands } }) {
                report.add("$name · skipped · PID unavailable")
                return false
            }
            parked()
            val start = now()
            val end = start + (if (plan == null) seconds else MIXED_SECONDS)*1000L
            val stats = LabStats("$name · $label",start)
            var index = 0
            var shown = -1L
            var note = ""
            try {
                while (now() < end) {
                    checkStop()
                    if (now()-guardAt >= 2000) parked()
                    val remaining = end-now()
                    if (remaining <= 0) break
                    val left = (remaining+999)/1000
                    if (left != shown) { progress("$name · $label · ${left}s"); shown = left }
                    val cmd = plan?.next(now()) ?: cmds[index++ % cmds.size]
                    val tx = ask(cmd,name)
                    stats.add(tx)
                    plan?.accept(tx)
                    // A late answer could be mistaken for the reply to the next request.
                    if (cmd.isBlock && tx.samples.any { it.quality.endsWith(" 78") }) throw Halt("Stopped · the ECU asked for more time at $cmd")
                    if (tx.samples.any { it.signal == names[0x0D] && it.quality=="valid" && it.value.toDoubleOrNull()!=0.0 })
                        throw Halt("Stopped · vehicle moving")
                    if (cmd == "010D" && !tx.stationary()) throw Halt("Stopped · unreliable speed")
                    if (stats.streak >= 3 && plan == null) {
                        note = " · ended after 3 failures"
                        break
                    }
                }
            } catch (e: IOException) {
                note = " · interrupted"
                throw e
            } catch (e: Halt) {
                note = " · partial"
                throw e
            } finally {
                report.add(stats.summary(now(),note))
                if (plan != null && plan.retired.isNotEmpty()) report.add("Retired · "+plan.retired.joinToString())
            }
            return note.isEmpty()
        }
        var outcome = "Polling tests complete"
        try {
            progress("Checking protocol and ECU")
            val protocol = ask("ATDPN").samples.singleOrNull()?.value
            if (protocol !in setOf("6","A6","8","A8"))
                throw Halt("Requires 11-bit CAN with headers")
            val ecu = ask("0100").samples.singleOrNull()?.takeIf { it.quality=="valid" }?.source
                ?: throw Halt("Requires a single CAN responder with headers")
            source = ecu
            report.add("Protocol $protocol · ECU $ecu · ${tests.joinToString { it.title }}")
            parked()
            if (!ask("010C").goodLab) throw Halt("No valid RPM baseline")
            if (!stage("RPM","Standard 010C",listOf("010C"))) throw Halt("Unreliable RPM baseline")
            val countOK = LabTest.Count in tests && stage("COUNT","010C1",listOf("010C1"))
            if (LabTest.Group in tests) {
                val singles = priority.filter { it in commands }
                stage("SINGLE","Individual · "+singles.joinToString(" "),singles)
                for (n in listOf(2,3)) {
                    val cmd = "01"+priority.take(n).joinToString("") { it.drop(2) }
                    val passed = stage("GROUP$n",cmd,listOf(cmd))
                    if (n==2 && passed && countOK)
                        stage("PAIR1","010C0D1",listOf("010C0D1"))
                }
            }
            // A missing prompt leaves the serial stream unsynchronized. Never
            // include the long request in a combined run, even with stale UI state.
            if (tests == setOf(LabTest.Six)) {
                val cmd = "01" + priority.take(6).joinToString("") { it.drop(2) }
                stage("GROUP6",cmd,listOf(cmd))
            }
            if (LabTest.Blocks in tests) {
                parked()
                if (blocks == null) report.add("Blocks skipped · no usable vehicle file for this car")
                else if (!blocks.matches(protocol,ask("0100"),ask("0904"))) report.add("Blocks skipped · the car no longer matches its vehicle file")
                else {
                    header = true
                    if (blocks.enter.all(::setting)) {
                        stage("PHYSICAL","RPM from one ECU",listOf("010C"))
                        for (id in blocks.timed) stage("B$id","Block $id",listOf(id))
                    } else {
                        restore()
                        report.add("Blocks skipped · the scanner refused the address")
                    }
                }
            }
            if (LabTest.Schedule in tests || LabTest.Trim in tests) {
                val supported = commands.filter { it.startsWith("01") && it.drop(2).toIntOrNull(16) in names }
                fun mixed(name: String,title: String,trim: Boolean,due: Boolean) {
                    val schedule = LabSchedule(supported,if (header) blocks!!.commands else emptyList(),trim,due)
                    stage(name,title,emptyList(),schedule)
                }
                report.add("Mixed trials use Fuel weights as baseline. Manufacturer blocks included · ${if (header) "yes" else "no"}")
                mixed("WEIGHT","Weighted baseline",false,false)
                if (LabTest.Trim in tests) mixed("SLOW","Reduced background",true,false)
                if (LabTest.Schedule in tests) mixed("DUE","Age and latency",true,true)
            }
            restore()
            if (LabTest.Timing in tests) {
                for ((name,settings) in listOf("AT1" to listOf("ATAT1"),"AT2" to listOf("ATAT2"),
                    "100ms" to listOf("ATAT0","ATST19"),"60ms" to listOf("ATAT0","ATST0F"),
                    "40ms" to listOf("ATAT0","ATST0A"))) {
                    parked()
                    timing = true
                    val ok = settings.all { setting(it) }
                    if (!ok) report.add("$name skipped · setting rejected")
                    val passed = ok && stage("WAIT$name",settings.joinToString(" "),listOf("010C"))
                    restore()
                    if (!passed && settings.size>1) {
                        report.add("Shorter fixed waits skipped")
                        break
                    }
                }
                stage("RESTORED","RPM after defaults",listOf("010C"))
            }
            checkStop()
        } catch (e: Halt) {
            outcome = e.reason
        } catch (e: IOException) {
            val message = if (e.message == "010C0D0B11050F timed out")
                "Six-PID request timed out. Reconnect and use the standard tests."
            else e.message
            runCatching { save("Interrupted · $message\n\n" + report.joinToString("\n\n")) }
            throw IOException(message, e)
        } finally {
            restore()
        }
        return (listOf(outcome,"Valid requests and complete Mode 01 PIDs per wall second. Guard checks use time but earn no credit. Blocks count as replies only. Latency includes failed requests.") + report).joinToString("\n\n")
    }
}

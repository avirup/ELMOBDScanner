package com.avirup.elmobdscanner

import java.io.IOException

internal class Optimizer(private val session: TuneSession, private val extended: Boolean) {
    private class Halt(val reason: String): Exception()

    fun run(commands: List<String>, stopped: ()->Boolean, progress: (String)->Unit,
            checkpoint: (String)->Unit, request: (String,String)->Transaction): String {
        val log = StringBuilder()
        var lost = false
        val ecu = session.pair.ecu
        fun send(cmd: String, phase: String): Transaction {
            try { return request(cmd,phase) }
            catch (e: IOException) {
                lost=true
                checkpoint("Interrupted at $cmd · " + e.message + "\nPrevious plan retained\n$log")
                throw e
            }
        }
        fun ask(cmd: String, phase: String): Transaction {
            if (stopped()) throw Halt("Stopped")
            val tx = send(cmd,phase)
            if (cmd.withoutCount()=="010D" && !tx.received) throw Halt("Stationary check lost")
            if (tx.samples.any { it.signal==names[13] && it.quality=="valid" && it.value.toDoubleOrNull()!=0.0 })
                throw Halt("Stopped · moving")
            return tx
        }
        fun parked() {
            val speed = ask("010D","guard").samples.singleOrNull()
            if (speed?.source!=ecu || speed.quality!="valid" || speed.value.toDoubleOrNull()!=0.0)
                throw Halt("Stopped · stationary speed required")
        }
        fun running() {
            parked()
            val rpm = ask("010C","guard").samples.singleOrNull()
            if (rpm?.source!=ecu || rpm.quality!="valid" || (rpm.value.toDoubleOrNull() ?: 0.0)<=0)
                throw Halt("Idle the engine first")
        }
        fun measure(cmd: String, mode: Strategy, n: Int): Int? {
            val wire = if (mode==Strategy.Count) cmd+"1" else cmd
            val name = "${mode.title} · $wire"
            progress(name)
            val times = mutableListOf<Long>()
            repeat(n) { index ->
                if (index%4==0) running()
                val tx = ask(wire,"tune-${mode.name}")
                val ms = tx.endMs-tx.startMs
                if (ms !in 1..5000 || tx.samples.size!=members(cmd).size ||
                    tx.samples.any { it.source!=ecu || it.quality!="valid" }) {
                    log.appendLine("$name · rejected after $index valid · ${tx.samples.firstOrNull()?.quality}")
                    return null
                }
                times += ms
            }
            val cost = times.average().toInt()
            log.appendLine("$name · $n/$n · $cost ms mean · ${times.max()} ms max")
            return cost
        }
        fun trial(mode: Strategy, ids: Collection<String>, count: Int): Map<String,Int>? {
            parked()
            try {
                for (cmd in mode.setup(ecu)) {
                    if (ask(cmd,"settings").samples.singleOrNull()?.value!="OK") {
                        log.appendLine("${mode.title} · setup rejected")
                        return null
                    }
                }
                val results = linkedMapOf<String,Int>()
                for (cmd in ids) results[cmd] = measure(cmd,mode,count) ?: return null
                return results
            } finally {
                if (!lost) for (cmd in mode.reset())
                    if (send(cmd,"restore").samples.singleOrNull()?.value!="OK")
                        throw IOException("Restore failed at $cmd. Reconnect.")
            }
        }
        // Trial schedules own disposable memory. A rejected candidate must not
        // retire commands in the active session or mutate its persisted tune.
        fun mixed(plan: Tune?, label: String): AcquisitionStats {
            running()
            val mode = plan?.strategy ?: Strategy.Standard
            val trial = TuneSession(session.pair,plan) {}
            val readings = commands.filter { it.startsWith("01") && it in measurements &&
                it !in snapshotCommands && it !in session.memory.retired && it !in session.memory.probe }
            val critical = criticalPids.filter { it in readings }
            val stats = AcquisitionStats(critical)
            progress("$label · 30 seconds")
            try {
                for (cmd in mode.setup(ecu))
                    if (ask(cmd,"settings").samples.singleOrNull()?.value!="OK") throw Halt("Setup rejected")
                val schedule = TunedSchedule(readings,trial) { critical.toSet() }
                var now = ask("010D","guard").also {
                    if (!it.received) throw Halt("Stationary check lost")
                }.endMs
                val end = now+30000
                var guard = now
                var engine = now
                while (now<end) {
                    val cmd = when {
                        now-guard >= 900 -> "010D"
                        now-engine >= 1200 -> "010C"
                        else -> schedule.next(now) ?: throw Halt("No eligible requests")
                    }
                    val tx = ask(cmd,label)
                    if (tx.endMs<=now) throw Halt("Invalid sample time")
                    now=tx.endMs
                    val ids = members(cmd)
                    if ("010D" in ids) {
                        if (!tx.received) throw Halt("Stationary check lost")
                        guard=now
                    }
                    if ("010C" in ids) {
                        if (!tx.received || (tx.samples.getOrNull(ids.indexOf("010C"))?.value?.toDoubleOrNull() ?: 0.0)<=0)
                            throw Halt("Engine idle check lost")
                        engine=now
                    }
                    stats.add(tx)
                    schedule.accept(tx)
                }
                log.appendLine(label).append(stats.report())
                return stats
            } finally {
                if (!lost) for (cmd in mode.reset())
                    if (send(cmd,"restore").samples.singleOrNull()?.value!="OK")
                        throw IOException("Restore failed at $cmd. Reconnect.")
            }
        }
        fun commit(plan: Tune): Boolean {
            checkpoint("Verifying mixed workload · previous plan retained until complete\n$log")
            val control = mixed(session.tune,"Control")
            val candidate = mixed(plan,"Candidate")
            if (candidate.errors>0 || candidate.gap>control.gap ||
                candidate.throughput<control.throughput*.98) {
                log.appendLine("Mixed workload regressed · previous settings retained")
                return false
            }
            running()
            if (stopped()) throw Halt("Stopped")
            session.memory.verified(plan)
            session.save(plan)
            log.appendLine("Selected · ${plan.summary}")
            checkpoint(log.toString())
            return true
        }
        val primary = listOf("0C","0D","0B","11","05","0F","04","10","0E","42","06","5E")
            .filter { "01$it" in commands }
        fun group(n: Int) = "01"+primary.take(n).joinToString("")
        try {
            parked()
            val rpm = ask("010C","check").samples.singleOrNull()
            if (rpm?.source!=ecu || (rpm.value.toDoubleOrNull() ?: 0.0)<=0) throw Halt("Idle the engine first")
            if (extended) {
                var plan = session.tune ?: throw Halt("Optimize polling first")
                if (primary.size<4 || group(3) !in plan.costs) throw Halt("No validated three-PID base")
                for (n in 4..minOf(6,primary.size)) {
                    val cmd = group(n)
                    if (cmd in plan.costs) continue
                    checkpoint("Testing $cmd · previous settings retained if interrupted\n$log")
                    val ms = trial(plan.strategy,listOf(cmd),12)?.get(cmd) ?: break
                    val prev = plan.costs[group(n-1)] ?: break
                    if (ms*(n-1)>=prev*n*.95) {
                        log.appendLine("$cmd · insufficient gain over ${n-1} PIDs")
                        break
                    }
                    plan=plan.copy(costs=plan.costs+(cmd to ms))
                    if (!commit(plan)) break
                }
                return "Long group test finished · ${plan.summary}\n$log"
            }
            val base = measure("010C",Strategy.Standard,12) ?: throw Halt("Unreliable baseline")
            val accepted = linkedMapOf("010C" to base)
            val groups = mutableSetOf<String>()
            for (n in 2..minOf(3,primary.size)) groups += group(n)
            for (family in automaticGroups(commands,emptySet())) {
                for (n in 2..family.size) groups += groupCommand(family.take(n))
            }
            // Use the same workload for both sides. A slow single PID must
            // not make unrelated groups look artificially fast.
            val singles = mutableMapOf<String,Int?>("010C" to base)
            // Compare exact alternate orderings without assuming ECU symmetry.
            if (primary.size>=3) groups += groupCommand(members(group(3)).reversed())
            for (cmd in groups) {
                val ids = members(cmd)
                for (id in ids) if (id !in singles) singles[id]=measure(id,Strategy.Standard,4)
                if (ids.any { singles[it]==null }) continue
                val ms = measure(cmd,Strategy.Standard,8) ?: continue
                if (ms < ids.sumOf { singles.getValue(it)!! }*.9) accepted[cmd]=ms
                else log.appendLine("$cmd · insufficient gain")
            }
            val baseline = Tune(Strategy.Standard,accepted)
            var best = baseline
            val workload = accepted.keys.toList()
            for (mode in Strategy.entries.drop(1)) {
                if (mode==Strategy.Physical && ecu.length!=3) continue
                val result = trial(mode,workload,5) ?: continue
                if (result.values.sum() < best.costs.values.sum()*.90 && result.all { (k,v) -> v<=accepted.getValue(k)*1.15 })
                    best=Tune(mode,result)
            }
            // Repeat against a fresh control to avoid promoting transient improvements.
            if (best.strategy!=Strategy.Standard) {
                val control = trial(Strategy.Standard,workload,6)
                val repeat = trial(best.strategy,workload,8)
                if (control!=null && repeat!=null && repeat.values.sum()<control.values.sum()*.90 &&
                    repeat.all { (k,v) -> v<=control.getValue(k)*1.15 }) best=Tune(best.strategy,repeat)
                else {
                    best=baseline
                    log.appendLine("Gain did not repeat · testing default timing")
                }
            }
            commit(best)
            return "Optimization complete · ${session.tune?.summary ?: "default polling kept"}\n$log"
        } catch (e: Halt) {
            return "${e.reason} · last verified settings retained\n$log"
        }
    }
}

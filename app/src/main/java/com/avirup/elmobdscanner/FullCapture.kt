package com.avirup.elmobdscanner

import java.io.IOException

// Explicit opt-in for the ten engine blocks that answered the parked Eon survey.
// No addresses, commands or priority changes are accepted from imported JSON.
internal val eonPayloads = activeBlocks + "2114"
internal val eonBlankProbes = listOf("2105","2113")
internal val eonSweep = eonPayloads + eonBlankProbes

internal data class CaptureProgress(
    val reason: String = "Checking Eon identity",
    val saved: Map<String,Int> = emptyMap(),
    val recent: Map<String,Long> = emptyMap(),
    val probes: Map<String,String> = emptyMap()
) {
    fun missing(now: Long) = eonPayloads.filter { id ->
        recent[id]?.let { now-it > 30000 } != false
    }
    fun headline(now: Long): String {
        if (reason.isNotEmpty()) return reason
        val pending = missing(now)
        return if (pending.isEmpty()) "Hyundai 8/8 recent · raw saved"
        else "Hyundai " + (8-pending.size) + "/8 recent · waiting for " + pending.joinToString()
    }
    fun details() = eonPayloads.joinToString("  ") { it+":"+(saved[it] ?: 0) } +
        "\n" + eonBlankProbes.joinToString(" · ") { it+" "+(probes[it] ?: "pending") }
}

internal class FullCapture(private val publish: (CaptureProgress)->Unit) {
    private val totals = mutableMapOf<String,Int>()
    private val attempts = mutableMapOf<String,Int>()
    private val last = mutableMapOf<String,Long>()
    private val outcomes = mutableMapOf<String,String>()
    private var reason = "Checking Eon identity"
    private fun show() = publish(CaptureProgress(reason,totals.toMap(),last.toMap(),outcomes.toMap()))
    fun reset() {
        last.clear()
        outcomes.clear()
        reason="Checking Eon identity"
        show()
    }
    fun unavailable(message: String): Boolean {
        reason="Standard only · $message"
        show()
        return false
    }
    fun verified() {
        reason=""
        show()
    }
    // Called only after the main CSV and the raw block writer have flushed.
    fun saved(tx: Transaction) {
        val id=tx.command
        attempts[id]=(attempts[id] ?: 0)+1
        val data=blockData(id,tx.raw)
        outcomes[id]=when {
            tx.usableBlock() -> {
                totals[id]=(totals[id] ?: 0)+1
                last[id]=tx.endMs
                "saved"
            }
            data==null -> "no reply"
            data.length!=blockSizes[id]?.times(2) -> "layout changed"
            data.all { it=='0' } || data.all { it=='F' } -> "blank"
            else -> "invalid"
        }
        show()
    }
    fun summary() = buildString {
        appendLine("Full Hyundai capture · " + eonPayloads.count { it in totals } + "/8 data blocks saved")
        if (reason.isNotEmpty()) appendLine(reason)
        for (id in eonSweep) appendLine("$id · " + (totals[id] ?: 0) + " usable / " +
            (attempts[id] ?: 0) + " requests · last " + (outcomes[id] ?: "not checked"))
    }
}

// Acquisition stays on the single trip socket. Even on slow adapters, allocate
// a block slot after bounded standard work instead of waiting for unused capacity.
internal fun fullTrip(commands: List<String>, session: TuneSession?, capture: FullCapture,
    stopped: ()->Boolean, status: (String)->Unit, now: ()->Long, demand: ()->Set<String>,
    additional: Set<String>, request: (String,String)->Transaction) {
    capture.reset()
    var direct=false
    var lost=false
    fun setup(cmd: String) = request(cmd,"setup").samples.singleOrNull()?.value
    fun restore() {
        if (direct) {
            direct=false
            if (setup("ATSH7DF")!="OK") throw IOException("Cannot restore ECU address. Reconnect.")
        }
    }
    fun identify(): Boolean {
        if (stopped()) return false
        if (setup("ATDPN") !in setOf("6","A6")) return capture.unavailable("CAN protocol 6 required")
        if (stopped() || setup("ATH1")!="OK") return capture.unavailable("ECU headers unavailable")
        if (session!=null && (session.pair.ecu!="7E8" || session.pair.bus!="6" ||
            session.pair.calibration?.let { it!=Definitions.EON_CAL }==true))
            return capture.unavailable("different engine ECU")
        if (stopped()) return false
        fun calibration() = request("0904","setup").samples.singleOrNull {
            it.source=="7E8" && it.quality=="valid" && !it.value.startsWith("Hex ")
        }?.value
        var cal=calibration()
        if (cal!=null && cal!=Definitions.EON_CAL) return capture.unavailable("different calibration")
        if (stopped()) return false
        direct=true
        if (setup("ATSH7E0")!="OK") return capture.unavailable("engine address rejected")
        repeat(3) {
            if (stopped()) return false
            val rpm=request("010C","live").samples.singleOrNull()
            if (rpm?.source!="7E8" || rpm.quality!="valid") {
                if (it==2) return capture.unavailable("no RPM from 7E8")
                return@repeat
            }
            if (stopped()) return false
            if (cal==null) cal=calibration()
            if (cal!=null) {
                if (cal!=Definitions.EON_CAL) return capture.unavailable("different calibration")
                capture.verified()
                return true
            }
        }
        return capture.unavailable("0904 missing · reconnect while parked")
    }
    try {
        val matched=identify()
        if (!matched) restore()
        status(if (matched) "Recording · checking all Hyundai blocks" else "Recording · standard OBD only")
        val local=session?.let { TuneSession(it.pair,null) {} }
        val schedule=TunedSchedule(commands,local) { demand() }
        val extra=ArrayDeque(additional.filterNot { it in commands })
        var nextExtra=now()+3000
        var nextProbe=0L
        var probe=0
        var index=0
        var slots=0
        val refs=ResearchPlan(activeBlocks,emptyList())
        val rotation=mutableMapOf<String,Int>()
        val times=mutableMapOf<String,Long>()
        fun standard(cmd: String) {
            val tx=request(cmd,"live")
            schedule.accept(tx)
            if (tx.received) for (id in members(cmd)) times[id]=tx.endMs
        }
        while (!stopped()) {
            val cmd=schedule.next(now())
            if (cmd!=null) standard(cmd) else Thread.sleep(50)
            if (stopped()) break
            if (extra.isNotEmpty() && now()>=nextExtra) {
                val id=extra.removeFirst()
                if (request(id,"diagnostic-live").received) extra.addLast(id)
                nextExtra=now()+3000
            }
            if (!matched || stopped()) continue
            val first=index<eonSweep.size
            if (++slots < (if (first) 1 else 3) && cmd!=null) continue
            slots=0
            val id=when {
                first -> eonSweep[index++].also { nextProbe=now()+30000 }
                now()>=nextProbe -> eonBlankProbes[probe++ % 2].also { nextProbe=now()+30000 }
                else -> eonPayloads[(index++ - eonSweep.size) % eonPayloads.size]
            }
            if (id in activeBlocks) {
                val choices=refs.refs(id,commands)
                if (choices.isNotEmpty()) {
                    val n=rotation[id] ?: 0
                    rotation[id]=n+1
                    val ref=choices[n % choices.size]
                    if (now()-(times[ref] ?: -1000L)>300) standard(ref)
                }
            }
            if (stopped()) break
            val tx=request(id,"hyundai-live")
            capture.saved(tx)
            if (index==eonSweep.size && id==eonSweep.last()) status("Recording · Hyundai and OBD")
        }
    } catch (e: TransportLost) {
        lost=true
        capture.reset()
        throw e
    } finally {
        if (!lost) restore()
    }
}

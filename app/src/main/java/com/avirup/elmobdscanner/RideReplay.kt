package com.avirup.elmobdscanner

import java.io.File
import java.io.Writer
import java.security.MessageDigest
import kotlin.math.abs

internal data class ResearchRide(val file: File, val vehicle: String?, val bus: String?, val ecu: String?,
    val calibration: String?, val versions: String, val complete: Boolean) {
    val name get() = file.name
    fun matches(pkg: VehicleKnowledge) = bus==pkg.bus && ecu==pkg.ecu && calibration==pkg.calibration &&
        (pkg.vehicle==null || vehicle==pkg.vehicle)
    val events get() = File(file.parentFile?.parentFile,"diagnostic-reports/" + file.nameWithoutExtension + "-events.csv")
}

internal data class Assessment(
    var decoded: Int=0, var unmatched: Int=0, var matched: Int=0, var contradictions: Int=0, var changes: Int=0,
    var low: Double?=null, var high: Double?=null, var worstError: Double=0.0, var worstAge: Long=0,
    val rejected: MutableMap<String,Int> = linkedMapOf(), val conditions: MutableSet<String> = linkedSetOf()
) {
    val failed get() = rejected.values.sum()
    val usable get() = matched>=3 && contradictions==0
    fun describe() = buildString {
        append("$decoded decoded · $failed failed · $changes changes · $matched paired")
        if (low!=null) append(" · $low–$high")
        if (unmatched>0) append(" · $unmatched without a nearby reference")
        if (matched>0) append(" · max error " + number(worstError) + " · max skew $worstAge ms")
        if (contradictions>0) append(" · $contradictions contradictions")
        if (rejected.isNotEmpty()) append(" · " + rejected.entries.joinToString())
        if (conditions.isNotEmpty()) append(" · " + conditions.joinToString())
    }
}

internal data class ReplayResult(val fingerprint: String, val fields: Map<String,Assessment>,
    val blocks: Int, val exported: Int, val missing: Int, val events: Int, val polling: String, val moving: Boolean)

// The app's transaction CSV quotes every field, including multiline ELM replies.
// Skip torn trailing rows. Never treat an embedded line as another transaction.
private fun File.rows(limit: Int = Int.MAX_VALUE, consume: (List<String>)->Unit) {
    bufferedReader().use { reader ->
        require(reader.readLine()?.startsWith("response_utc,request_elapsed_ms,response_elapsed_ms,")==true) {
            "Unsupported recording header"
        }
        val cells = ArrayList<String>(12)
        val value = StringBuilder()
        var quoted = false
        var remaining=limit
        while (remaining-->0) {
            val line = reader.readLine() ?: break
            var i = 0
            while (i<line.length) {
                val c = line[i++]
                when {
                    c=='"' && quoted && line.getOrNull(i)=='"' -> { value.append('"'); i++ }
                    c=='"' -> quoted = !quoted
                    c==',' && !quoted -> { cells.add(value.toString()); value.clear() }
                    else -> value.append(c)
                }
            }
            require(value.length<=262144 && cells.size<=12) { "Malformed recording" }
            if (quoted) value.append('\n') else {
                cells.add(value.toString())
                if (cells.size==12) consume(cells)
                cells.clear()
                value.clear()
            }
        }
    }
}

// Unindexed pre-4D recordings may contain setup replies. Keep them unverified
// for review and use the actual responder and calibration only for offline replay.
internal fun ResearchRide.identifyLegacy(): ResearchRide {
    if (bus!=null && ecu!=null && calibration!=null) return this
    return runCatching {
        val protocols=mutableSetOf<String>()
        val labels=mutableSetOf<Pair<String,String>>()
        val sources=mutableSetOf<String>()
        file.rows(64) { r ->
            if (r[9]=="valid") when (r[4]) {
                "ATDPN" -> protocols.add(r[7].removePrefix("A"))
                "0904" -> labels.add(r[5] to r[7])
                "010C","010D" -> sources.add(r[5])
            }
        }
        val label=labels.singleOrNull()
        val responder=ecu ?: label?.first ?: sources.singleOrNull()
        if (label!=null && (label.first!=responder || calibration!=null && label.second!=calibration)) return this
        copy(bus=bus ?: protocols.singleOrNull(),ecu=responder,calibration=calibration ?: label?.second)
    }.getOrDefault(this)
}

private data class PointAt(val ms: Long, val value: Double)
private val markerPattern = Regex("(AC|Headlights|Blower) (On|Off)|(Clutch|Brake) (Down|Up)|Scanner gap|Scanner reconnected")
private val engineReads = Regex("21[0-9A-F]{2}|22[0-9A-F]{4}")

internal fun ResearchRide.replay(pkg: VehicleKnowledge?, out: Writer? = null): ReplayResult {
    require(pkg==null || matches(pkg)) { "Definition target mismatch" }
    val digest = MessageDigest.getInstance("SHA-256")
    val fields = pkg?.fields.orEmpty().associateBy { it.key }
    val results = fields.mapValues { Assessment() }
    val prior = mutableMapOf<String,Double>()
    val refs = mutableMapOf<String,PointAt>()
    val events = if (!events.isFile) emptyList() else events.bufferedReader().useLines { lines ->
        lines.mapNotNull {
            val row = it.split(',',limit=4)
            val label = row.getOrNull(3)?.trim('"') ?: return@mapNotNull null
            val ms = row[1].toLongOrNull() ?: return@mapNotNull null
            if (markerPattern.matches(label)) ms to label else null
        }.sortedBy { it.first }.toList()
    }
    var event = 0
    var accessory = -100000L
    var speedChange = ""
    var moving = false
    var blocks = 0
    var exported = 0
    var missing = 0
    var origin = -1L
    var lastWire = ""
    var lastBlock = ""
    var lastGroup = ""
    var raw = ""
    var lastTime = -1L
    val stats = AcquisitionStats(criticalPids)
    out?.write("elapsed_ms,kind,command,field,value,quality,reference_pid,reference_value,skew_ms,error,conditions\n")
    fun conditions(ms: Long) = buildSet {
        fun recent(pid: String, age: Long=2000) = refs[pid]?.takeIf { ms-it.ms in 0..age }?.value
        val coolant = recent("0105",8000)
        val rpm = recent("010C")
        val speed = recent("010D")
        if (coolant!=null && coolant<50 && rpm!=null && rpm>0) add("cold")
        if (speed==0.0 && rpm!=null && rpm in 500.0..1100.0 && coolant!=null && coolant>=75) add("warm-idle")
        if (rpm!=null && rpm>=1600) add("raised-rpm")
        if (speed!=null && speed>5) {
            add("moving")
            if (speedChange.isNotEmpty()) add(speedChange)
            if (rpm!=null && rpm>1500 && (recent("010B") ?: 100.0)<25 && speedChange!="acceleration") add("overrun")
        }
        if (ms-accessory in 0..3000) add("accessory")
    }
    file.rows { row ->
        val start = row[1].toLongOrNull() ?: return@rows
        val ms = row[2].toLongOrNull() ?: return@rows
        if (start<0 || ms<start || ms<lastTime) return@rows
        lastTime=ms
        if (origin<0) origin=start
        val elapsed = ms-origin
        while (event<events.size && events[event].first<=ms) {
            val (t,label) = events[event++]
            if (label.startsWith("Scanner")) {
                refs.clear()
                prior.clear()
                speedChange=""
                accessory=-100000L
            } else if (label.substringBefore(' ') in setOf("AC","Headlights","Blower")) accessory=t
            out?.write("" + (t-origin) + ",marker,,,," + label + ",,,,,\n")
        }
        val cmd = row[4]
        if (row[0].isNotEmpty() || row[10].isNotEmpty()) raw=row[10]
        val wire = "$start/$ms/$cmd"
        if (cmd.startsWith("01") && cmd.length==4 && cmd in measurements && wire!=lastWire) {
            lastWire=wire
            if (row[9]=="cached") return@rows
            val n = row[7].toDoubleOrNull()?.takeIf { it.isFinite() && row[9]=="valid" && row[5]==ecu }
            if (n==null) refs.remove(cmd) else {
                val old=refs.put(cmd,PointAt(ms,n))
                if (cmd=="010D" && n>5) moving=true
                if (cmd=="010D") speedChange=when {
                    old==null || ms-old.ms !in 1..2000 -> ""
                    n-old.value>=2 -> "acceleration"
                    abs(n-old.value)<=1 -> "steady"
                    else -> ""
                }
            }
            val quality = if (row[9]=="valid" && row[5]==ecu) "valid" else if (row[9]=="Timeout") "Timeout" else "missing"
            val grouped = row[11].substringAfterLast('-').takeIf { it.startsWith("01") && it.length>4 &&
                it.length<=15 && cmd in members(it) && members(it).all { id -> id in measurements } }
            val prompt = "$start/$ms/$grouped"
            if (grouped==null || lastGroup!=prompt) {
                stats.add(Transaction(grouped ?: cmd,start,ms,"",listOf(Reading(cmd,"",n?.toString().orEmpty(),"",quality))))
                lastGroup=prompt
            }
            out?.write("$elapsed,standard,$cmd,," + (n ?: "") + ",$quality,,,,," + conditions(ms).joinToString("|")+"\n")
            digest.update("$wire/$n\n".toByteArray())
            return@rows
        }
        if (!engineReads.matches(cmd) || lastBlock==wire) return@rows
        lastBlock=wire
        val tx = Transaction(cmd,start,ms,raw,listOf(Reading(cmd,"","","",row[9])))
        val body = labMessage(raw.removeSuffix(">"))?.takeIf { it.first==ecu }?.second
        val prefix = "6"+cmd.drop(1)
        val data = body?.takeIf { it.startsWith(prefix) }?.drop(prefix.length)
        digest.update("$wire/$data\n".toByteArray())
        if (data==null) missing++ else blocks++
        // Export only known engine telemetry layouts. Never copy identity DIDs or AT traffic.
        if (cmd in activeBlocks && data!=null && data.length==blockSizes[cmd]?.times(2) &&
            ecu=="7E8" && calibration==Definitions.EON_CAL) {
            exported++
            out?.write("$elapsed,payload,$cmd,,$data,hex,,,,,\n")
        }
        val decoded = pkg?.decode(tx,false) ?: return@rows
        for (sample in decoded.samples) {
            val field = fields[sample.signal] ?: continue
            val result = results.getValue(field.key)
            val rule = field.reference
            val value = sample.value.toDoubleOrNull()?.takeIf(Double::isFinite)
            val ref = rule?.let { refs[it.pid] }?.takeIf { ms-it.ms in 0..rule.skewMs.toLong() }
            var delta: Double?=null
            val conditions = conditions(ms)
            if (sample.quality !in setOf("experimental","unscaled")) {
                result.rejected[sample.quality]=(result.rejected[sample.quality] ?: 0)+1
                if (sample.quality in setOf("out-of-range","layout-mismatch")) result.contradictions++
            } else {
                result.decoded++
                if (value!=null) {
                    if (prior.put(field.key,value)?.let { it!=value }==true) result.changes++
                    result.low=minOf(result.low ?: value,value)
                    result.high=maxOf(result.high ?: value,value)
                    if (rule!=null && ref==null) result.unmatched++
                    if (ref!=null) {
                        delta=abs(value-ref.value)
                        result.matched++
                        result.worstAge=maxOf(result.worstAge,ms-ref.ms)
                        result.worstError=maxOf(result.worstError,delta)
                        if (delta>rule.tolerance) result.contradictions++ else result.conditions.addAll(conditions)
                    }
                }
            }
            if (cmd in activeBlocks && ecu=="7E8" && calibration==Definitions.EON_CAL) {
                val alias = "F"+(pkg.fields.indexOf(field)+1)
                out?.write(listOf(elapsed,"replay",cmd,alias,value ?: "",sample.quality,rule?.pid.orEmpty(),
                    ref?.value ?: "",ref?.let { ms-it.ms } ?: "",delta ?: "",conditions.joinToString("|")).joinToString(",")+"\n")
            }
        }
    }
    return ReplayResult(digest.digest().joinToString("") { hex(it.toInt() and 255) },results,blocks,exported,missing,event,stats.report(),moving)
}

package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.*
import java.io.File
import java.io.Writer
import java.security.MessageDigest
import kotlin.math.abs

internal data class ResearchRide(val file: File, val vehicle: String?, val bus: String?, val ecu: String?,
    val calibration: String?, val versions: String, val complete: Boolean, val vehicleFile: String? = null) {
    val name get() = file.name
    // Either the software version is listed, or the driver used this file for the recorded test.
    fun fits(id: String, rules: List<MatchRule>) = bus != null && ecu != null &&
        (matchLevel(rules,VehicleFacts(bus,ecu,calibration)) == MatchLevel.Exact || vehicleFile?.substringBefore('@') == id)
    val events get() = File(file.parentFile?.parentFile,REPORTS + "/" + file.nameWithoutExtension + "-events.csv")
}

// The standard reading that a field claims to repeat. The app decides this, never the file.
internal val VehicleField.reference get() = measurements.entries.find { (id,m) ->
    id.startsWith("01") && m.id == meaning && m.unit == unit }?.key
internal fun VehicleFile.key(field: VehicleField) = "$id/${field.id}@${field.version}"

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

private data class PointAt(val ms: Long, val value: Double)
private val markerPattern = Regex("(AC|Headlights|Blower) (On|Off)|(Clutch|Brake) (Down|Up)|Scanner gap|Scanner reconnected")
private val blockServices = setOf("17","18","19","1A","21","22")

internal fun ResearchRide.replay(pkg: VehicleFile?, out: Writer? = null): ReplayResult {
    require(pkg==null || fits(pkg.id,pkg.matches)) { "This file does not fit the recorded car" }
    val digest = MessageDigest.getInstance("SHA-256")
    val results = pkg?.fields.orEmpty().associate { pkg!!.key(it) to Assessment() }
    val columns = pkg?.fields.orEmpty().withIndex().associate { (i,field) -> pkg!!.key(field) to "F"+(i+1) }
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
        if (cmd.take(2) !in blockServices || lastBlock==wire) return@rows
        lastBlock=wire
        val requests = pkg?.requests.orEmpty().filter { it.read==cmd }
        val request = requests.find { ecuMessage(bus!!,raw,pkg!!.module(it.module).reply)?.first==pkg.module(it.module).reply } ?: requests.firstOrNull()
        val reply = request?.let { pkg!!.reply(bus!!,it,raw,null) }
        val data = if (reply!=null) reply.payload else if (bus==null || ecu==null) null else
            ecuMessage(bus,raw,ecu)?.takeIf { it.first==ecu }?.second?.takeIf { it.startsWith(echoOf(cmd)) }?.drop(echoOf(cmd).length)
        digest.update("$wire/$data\n".toByteArray())
        if (data==null) missing++ else blocks++
        // Export only blocks described by the file. Never copy private replies or scanner commands.
        if (request==null || reply==null || request.private) return@rows
        if (data!=null && request.length!=null) {
            exported++
            out?.write("$elapsed,payload,$cmd,,$data,hex,,,,,\n")
        }
        if (!reply.answered) {
            val reason = reply.kind.name.lowercase().replace('_','-')
            for (field in pkg!!.fields(request)) results.getValue(pkg.key(field)).let {
                it.rejected[reason]=(it.rejected[reason] ?: 0)+1
                if (reply.kind in setOf(Reply.TRUNCATED,Reply.MALFORMED)) it.contradictions++
            }
            return@rows
        }
        val conditions = conditions(ms)
        for (sample in reply.values) {
            val field = sample.field
            val key = pkg!!.key(field)
            val result = results.getValue(key)
            val quality = sample.state.quality
            // A repeated item has no single standard reading to compare with.
            val pid = field.reference.takeIf { sample.item==null }
            val value = sample.number?.takeIf { it.isFinite() && sample.state==ValueState.Good }
            val ref = pid?.let(refs::get)?.takeIf { ms-it.ms in 0..TestLimits.SKEW_MS }
            var delta: Double?=null
            if (sample.state!=ValueState.Good) {
                result.rejected[quality]=(result.rejected[quality] ?: 0)+1
                if (sample.state==ValueState.OutOfRange) result.contradictions++
            } else {
                result.decoded++
                if (value!=null) {
                    if (prior.put(key+"/"+sample.item,value)?.let { it!=value }==true) result.changes++
                    result.low=minOf(result.low ?: value,value)
                    result.high=maxOf(result.high ?: value,value)
                    if (pid!=null && ref==null) result.unmatched++
                    if (ref!=null) {
                        delta=abs(value-ref.value)
                        result.matched++
                        result.worstAge=maxOf(result.worstAge,ms-ref.ms)
                        result.worstError=maxOf(result.worstError,delta)
                        result.conditions.addAll(conditions)
                    }
                }
            }
            out?.write(listOf(elapsed,"replay",cmd,columns.getValue(key),value ?: "",quality,pid.orEmpty(),
                ref?.value ?: "",ref?.let { ms-it.ms } ?: "",delta ?: "",conditions.joinToString("|")).joinToString(",")+"\n")
        }
    }
    return ReplayResult(digest.digest().joinToString("") { hex(it.toInt() and 255) },results,blocks,exported,missing,event,stats.report(),moving)
}

package com.avirup.elmobdscanner

// Complete classic SAE Mode 01 pages through torque data. Only used while parked.
// Normal polling uses the discovered standard measurements.
internal val extraPids = mapOf(
    0x02 to "Freeze DTC", 0x08 to "STFT bank 2", 0x09 to "LTFT bank 2",
    0x12 to "Secondary air", 0x1D to "Oxygen sensors (four banks)", 0x1E to "Auxiliary input",
    0x22 to "Rail pressure relative to manifold", 0x23 to "Rail gauge pressure",
    0x2C to "Commanded EGR", 0x2D to "EGR error", 0x32 to "Evap pressure",
    0x41 to "Readiness this drive cycle", 0x46 to "Ambient temperature",
    0x47 to "Throttle B", 0x48 to "Throttle C", 0x4A to "Pedal E", 0x4B to "Pedal F",
    0x4C to "Commanded throttle", 0x4D to "Runtime with MIL", 0x4E to "Time since clear",
    0x4F to "Maximum sensor values", 0x50 to "Maximum MAF", 0x53 to "Absolute evap pressure",
    0x54 to "Evap pressure offset", 0x59 to "Absolute fuel rail pressure",
    0x5A to "Relative pedal", 0x5B to "Hybrid battery life", 0x5D to "Injection timing",
    0x5F to "Emission standard", 0x61 to "Driver torque demand", 0x62 to "Actual torque",
    0x63 to "Reference torque", 0x64 to "Torque curve"
)

private fun surveyWidth(id: Int) = when (id) {
        0x64 -> 5
        in 0x24..0x2B, in 0x34..0x3B, 0x41, 0x4F, 0x50 -> 4
        2, in 0x15..0x1B, 0x22, 0x23, 0x32, in 0x3C..0x3F, 0x4D, 0x4E,
        in 0x53..0x59, 0x5D, 0x63 -> 2
        else -> 1
    }

// The survey decoder remains the authority for compound and bit-packed fields.
internal val surveyDefinitions by lazy {
    (1..0x64).filter { it % 32 != 0 && it !in names }.flatMap { id ->
        val size = surveyWidth(id)
        standardPid(id, "00".repeat(size), "definition").mapIndexed { i, r ->
            Measurement("survey.${hex(id)}.$i", "01"+hex(id), r.signal, r.unit, size, 3000,
                confidence=if (r.quality=="valid") Confidence.Standard else Confidence.Raw,
                formula="standardPid(${hex(id)}) field $i")
        }
    }
}

internal fun standardPid(id: Int, data: String, source: String): List<Reading> {
    val label = names[id] ?: extraPids[id] ?: "PID ${hex(id)}"
    fun bad() = listOf(Reading(label, source, "", "", "Unexpected data length"))
    if (id % 32 == 0) return if (data.length == 8)
        listOf(Reading("Support ${hex(id)}", source, data, "bitmap")) else bad()
    if (id in names) {
        val expected = measurements.getValue("01"+hex(id)).bytes
        if (data.length != expected * 2) return bad()
        return readings("01"+hex(id), "41"+hex(id)+data).map { it.copy(source = source) }
    }
    val size = surveyWidth(id)
    if (data.length != size * 2) return bad()
    val b = data.chunked(2).map { it.toInt(16) }
    val a = b[0]
    val word = 256*a + b.getOrElse(1) { 0 }
    fun sample(n: Number, unit: String, name: String = label) = Reading(name,source,number(n.toDouble()),unit)
    fun trim(n: Int, name: String) = if (n == 255) Reading(name,source,"","%","Unavailable")
        else sample(measurements.getValue("0106").scale!!.apply(n),"%",name)
    return when (id) {
        in 0x15..0x1B -> {
            val name = "Oxygen sensor ${id-0x13}"
            listOf(sample(measurements.getValue("0114").scale!!.apply(a),"V",name),trim(b[1],"$name trim"))
        }
        in 0x24..0x2B, in 0x34..0x3B -> {
            val name = "Wideband sensor ${id%16-3}"
            val cd = b[2]*256+b[3]
            listOf(sample(word/32768.0,"ratio","$name lambda"), if (id < 0x30)
                sample(cd/8192.0,"V",name) else sample(cd/256.0-128,"mA",name))
        }
        in 0x55..0x58 -> {
            val type = if (id%2 == 1) "Short" else "Long"
            val bank = if (id <= 0x56) 1 else 2
            listOf(trim(a,"$type secondary trim B$bank"),trim(b[1],"$type secondary trim B${bank+2}"))
        }
        0x64 -> b.mapIndexed { i, n -> sample(n-125,"%","Torque ${if (i==0) "idle" else "point $i"}") }
        0x4F -> listOf(sample(a,"ratio","Max lambda"), sample(b[1],"V","Max O₂"),
            sample(b[2],"mA","Max O₂ current"), sample(b[3]*10,"kPa","Max MAP"))
        else -> listOf(when (id) {
            2 -> Reading(label,source,if (word == 0) "None" else dtc(data),"")
            8,9,0x2D -> sample(measurements.getValue("0106").scale!!.apply(a),"%")
            0x22 -> sample(word*0.079,"kPa")
            0x23,0x59 -> sample(word*10,"kPa")
            0x32 -> sample(word.toShort()/4.0,"Pa")
            0x53 -> sample(word/200.0,"kPa")
            0x54 -> sample(word-32767,"Pa")
            in 0x3C..0x3F -> sample(word/10.0-40,"°C","Catalyst "+listOf("B1S1","B2S1","B1S2","B2S2")[id-0x3C])
            0x41 -> Reading(label,source,readiness(data),"")
            0x46 -> sample(a-40,"°C")
            0x2C,0x47,0x48,0x4A,0x4B,0x4C,0x5A,0x5B -> sample(measurements.getValue("0104").scale!!.apply(a),"%")
            0x4D,0x4E -> sample(word,"min")
            0x50 -> sample(a*10,"g/s")
            0x5D -> sample(word/128.0-210,"°")
            0x61,0x62 -> sample(a-125,"%")
            0x63 -> sample(word,"Nm")
            else -> Reading(label,source,data,"hex","unscaled")
        })
    }
}

internal val faultQueries = listOf("03","07","0A","020000","020200",
    "1901FF","1902FF","1903","1907FFFF","1908FFFF","190B","190C","190D","190E","1914","1915")

internal fun udsFaults(cmd: String, data: String, source: String): List<Reading> {
    val sub = cmd.substring(2,4)
    fun item(label: String, value: String) = Reading(label,source,value,"","experimental")
    fun bad() = listOf(Reading("UDS $sub",source,"","","Unexpected data length"))
    val flags = listOf("failed","failed this cycle","pending","confirmed","incomplete since clear",
        "failed since clear","incomplete this cycle","warning requested")
    fun status(s: String): String {
        val mask = s.toInt(16)
        return "0x$s " + flags.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.joinToString()
    }
    return when (sub) {
        "01","07" -> if (data.length != 8) bad() else listOf(
            item("Status availability",data.take(2)),item("DTC format", data.substring(2,4)),
            item("DTC count",data.takeLast(4).toInt(16).toString()))
        "04","06","09" -> {
            val code = cmd.substring(4,10)
            if (sub == "09") {
                if (data.length != 14 || data.substring(6,12) != code) return bad()
                return listOf(item("DTC $code severity",data.substring(2,4)), item("Functional unit",data.substring(4,6)),
                    item("DTC $code",status(data.takeLast(2))))
            }
            if (!data.startsWith(code) || data.length < 8) return bad()
            listOf(item("DTC $code", status(data.substring(6,8))),
                Reading(if (sub == "04") "Snapshot records" else "Extended records",source,
                    data.drop(8).ifEmpty { "No records" },"hex","unscaled"))
        }
        "03","14" -> {
            if (data.length % 8 != 0) return bad()
            data.chunked(8).map { r ->
                if (sub == "03") item("Snapshot DTC ${r.take(6)}", "Record 0x${r.takeLast(2)}")
                else item("Fault detection counter ${r.take(6)}",r.takeLast(2).toInt(16).toByte().toString())
            }.ifEmpty { listOf(item("UDS $sub","No records")) }
        }
        else -> {
            val title = when (sub) {
                "0B" -> "First failed"
                "0C" -> "First confirmed"
                "0D" -> "Most recent failed"
                "0E" -> "Most recent confirmed"
                "15" -> "Permanent"
                else -> "DTC"
            }
            val width = if (sub == "08") 12 else 8
            if (data.length < 2 || (data.length-2)%width != 0) return bad()
            data.drop(2).chunked(width).map {
                val severity = if (width == 12) " · severity ${it.take(2)} unit ${it.substring(2,4)}" else ""
                item("$title ${it.takeLast(8).take(6)}",status(it.takeLast(2))+severity)
            }.ifEmpty { listOf(item(title,"No matching codes")) }
        }
    }
}

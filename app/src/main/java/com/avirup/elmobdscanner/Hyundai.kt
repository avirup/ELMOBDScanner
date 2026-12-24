package com.avirup.elmobdscanner

import java.io.IOException

internal data class Field(
    val label: String, val bit: Int, val width: Int, val unit: String,
    val factor: Double = 1.0, val divisor: Double = 1.0, val offset: Double = 0.0,
    val little: Boolean = false, val signed: Boolean = false,
    val missingLow: Double? = null, val missingHigh: Double? = null
) {
    fun decode(bytes: List<Int>, source: String): Reading? {
        if (bit + width > bytes.size * 8) return null
        var raw = 0L
        for (i in 0 until width) {
            val p = bit + if (little) (width / 8 - i / 8 - 1) * 8 + i % 8 else i
            raw = (raw shl 1) or ((bytes[p / 8] shr (7 - p % 8)) and 1).toLong()
        }
        if (raw.toDouble() == missingLow || raw.toDouble() == missingHigh) return null
        val n = if (signed && raw >= (1L shl (width - 1))) raw - (1L shl width) else raw
        return Reading(label, source, number(n * factor / divisor + offset), unit, "experimental")
    }
}

private val identifiers = mapOf(
    "22F180" to "Boot software", "22F181" to "Application software",
    "22F182" to "Application data", "22F183" to "Boot fingerprint",
    "22F184" to "Application fingerprint", "22F185" to "Data fingerprint",
    "22F186" to "Active session", "22F197" to "System name",
    "22F198" to "Repair tester", "22F199" to "Programming date",
    "22F19A" to "Calibration tester", "22F19B" to "Calibration date",
    "22F187" to "Spare part number", "22F188" to "ECU software number",
    "22F189" to "ECU software version", "22F18A" to "Supplier",
    "22F18B" to "Manufacture date", "22F18C" to "ECU serial number",
    "22F190" to "VIN", "22F191" to "ECU hardware number",
    "22F192" to "Supplier hardware number", "22F193" to "Supplier hardware version",
    "22F194" to "Supplier software number", "22F195" to "Supplier software version"
)

internal val privateCommands = setOf("0902","22F190","22F18C","22F198","22F19A") + olderIdentification

internal val researchTargets = mapOf(
    "ECU counters without verified identifiers" to "Start attempts, lifetime fuel, idle hours, peak coolant and RPM, overheating, overspeed, ECU resets, battery disconnects, undervoltage and programming history.",
    "Warm idle · lights off / on" to "Alternator duty and load feedback, injector voltage correction and opening delay.",
    "Warm idle · AC off / on" to "AC request, cut-off reason and idle-up compensation, idle valve duty and learned correction.",
    "Neutral · clutch released / pressed" to "Clutch pedal and neutral switch states. Keep the parking brake applied.",
    "Cold idle / warm idle" to "Cold enrichment, long-term adaptation, lambda correction, oxygen heater duty and fuel pump relay.",
    "Engine off / idling" to "Cam and crank synchronisation, start counter, knock signal, cylinder roughness and contribution. Starter request and acceleration enrichment need time-series evidence."
)

internal enum class Experiment(val title: String, val description: String, val headers: List<String>) {
    All("Run all diagnostics", "One private archive with raw data and comparisons · includes VIN, serial numbers and fault history", emptyList()),
    Compare("Eon comparison", "Five observed blocks, repeated with standard reference readings", listOf("7E0")),
    Legacy("Older Hyundai and additional reads", "Legacy identification, fault records, local IDs and additional data identifiers", listOf("7E0")),
    Standard("Standard PID survey", "Current data, including unadvertised PIDs 01–64 hex", listOf("7E0")),
    Faults("Faults and freeze frames", "Standard codes, UDS status, snapshots and extended records", listOf("7E0")),
    Emissions("Emissions monitors", "Monitor results, readiness and in-use counters", listOf("7E0")),
    Engine("Engine", "Injection, ignition, misfires, fans and electrical readings", listOf("7E0")),
    Identity("ECU identification", "Private · includes VIN, serial and software identifiers", listOf("7E0")),
    Cluster("Instrument cluster", "Fuel, voltage and distance from cluster and engine", listOf("7E0","7C6")),
    Body("Body electronics", "Doors, belts, locks, lamps, switches and reverse", listOf("770","7A0")),
    Climate("Climate", "Vent and coolant temperatures where fitted", listOf("7B3")),
    Steering("Steering", "Steering angle and electric assist current", listOf("7D4")),
    Brakes("Brakes and wheels", "Wheel speeds, steering angle and brake pressure proxy", listOf("7D1")),
    Oxygen("Oxygen monitor", "Mode 06 · B1S1 test values and limits in raw counts", listOf("7E0"));

    fun commands(header: String): List<String> = when (this) {
        All -> emptyList()
        Compare -> List(3) { observedBlocks.toList() }.flatten()
        Legacy -> otherEngineReads + olderFaults + olderIdentification
        Standard -> (0..0x64).map { "01" + hex(it) }
        Faults -> faultQueries
        Emissions -> listOf("0600","0601","0602","0621","0631","0632","0639","063A","063B","063C","063D","063E","063F","0641",
            "0642","0643","0644","0645","0671","0681","06A1","06A2","06A3","06A4",
            "0900","0908","090B","0101","0141")
        Engine -> hyundaiFields.keys.toList()
        Identity -> listOf("0902","0904","0906","090A") + identifiers.keys
        Oxygen -> listOf("0601")
        else -> moduleFields.keys.filter { it.startsWith("$header.") }.map { it.substringAfter('.') }
    }
}

internal fun replyData(raw: String, source: String, prefix: String): String? {
    val reply = raw.removeSuffix(">")
    val message = if (prefix.startsWith("61") || prefix.startsWith("62"))
        canMessage(reply,source) else payloads(reply,prefix).singleOrNull { it.first == source }
    return message?.takeIf { it.first == source && it.second.startsWith(prefix) }?.second?.drop(prefix.length)
}

private fun monitorTests(mid: String, data: String, source: String): List<Reading> {
    // Each nine-byte monitor record repeats the MID. The first one was stripped with 4601.
    val records = (mid + data).chunked(18)
    if (records.any { it.length != 18 || !it.startsWith(mid) }) return emptyList()
    return records.flatMap { r ->
        val label = "MID $mid TID ${r.substring(2,4)} scale ${r.substring(4,6)}"
        listOf("value", "min", "max").mapIndexed { i, name ->
            Reading("$label $name", source, r.substring(6 + i*4, 10 + i*4).toInt(16).toString(), "raw", "unscaled")
        }
    }
}

private fun differences(old: String, data: String): String {
    if (old.length != data.length) return "Length changed ${old.length/2} → ${data.length/2} bytes"
    return data.indices.step(2).mapNotNull { i ->
        val a = old.substring(i,i+2)
        val b = data.substring(i,i+2)
        if (a == b) null else "${i/2} $a→$b"
    }.joinToString(", ").ifEmpty { "Unchanged" }
}

internal class ExperimentalRun(val test: Experiment, private val previous: Map<String,String>, private val extended: Boolean = false) {
    private var header = "7E0"
    private var active = test
    val stage get() = "${active.name}-$header"
    private val advertised = mutableSetOf<Int>()
    private val pages = mutableSetOf<Int>()
    private val followups = linkedSetOf<String>()
    private val codes = linkedSetOf<String>()
    private val additional = linkedSetOf<String>()
    private val reference = mutableMapOf<String,Double>()
    val current = mutableMapOf<String,String>()
    var finished = false
        private set

    fun decode(cmd: String, raw: String): List<Reading> {
        if (cmd.startsWith("01") && active != Experiment.Standard && active != Experiment.Emissions) {
            val samples = readings(cmd, raw)
            val value = samples.singleOrNull { it.source == "7E8" && it.quality == "valid" }
                ?.value?.toDoubleOrNull() ?: return samples
            if (active != Experiment.Engine || cmd == "010D") return samples
            reference[cmd] = value
            val extra = mutableListOf<Reading>()
            fun calculated(name: String, v: Double, unit: String) {
                extra += Reading(name, "7E8", number(v), unit, "derived")
            }
            if (cmd == "010C") calculated("Firing frequency", Definitions.eon.engine!!.firingHz(value), "Hz")
            if (cmd == "0133") reference["010B"]?.let { calculated("Manifold vacuum", vacuumAt(value,it), "kPa") }
            if (cmd == "010F") reference["010B"]?.let {
                calculated("Manifold air density", densityAt(it,value), "kg/m³")
            }
            if (cmd in setOf("0104","0142","010C","010B","0106")) {
                val old = previous[cmd]?.toDoubleOrNull()
                if (old != null) calculated("${samples.first().signal} change vs last snapshot", value-old, samples.first().unit)
                current[cmd] = value.toString()
            }
            return samples + extra
        }
        if (cmd.startsWith("AT") || cmd == "0904") return diagnosticReadings(cmd, raw)
        val source = hex(header.toInt(16) + 8)
        val key = "$header.$cmd"
        val service = cmd.take(2)
        val prefix = hex(service.toInt(16) + 0x40) + when (service) {
            "19" -> cmd.substring(2,4)
            "17","18" -> ""
            else -> cmd.drop(2)
        }
        val data = replyData(raw, source, prefix)
        val rejection = replyData(raw, source, "7F" + cmd.take(2))
        fun unavailable(reason: String) = listOf(Reading(key,
            if (data != null || rejection != null) source else "Unknown", "", "", reason))
        val error = raw.lines().map { it.trim().uppercase() }.firstOrNull {
            it in setOf("NO DATA", "?", "STOPPED", "UNABLE TO CONNECT") || "ERROR" in it || "FULL" in it
        }
        if (error != null) return unavailable(error)
        if (rejection != null) return unavailable("Negative response 0x$rejection")
        if (source == "7E8" && cmd in blockSizes && data != null && data.length != 2*blockSizes.getValue(cmd))
            return unavailable("Unexpected layout")
        if (data != null && service == "19") {
            val rows = udsFaults(cmd, data, source)
            if (header == "7E0" && cmd in listOf("1902FF","1903") && rows.first().quality == "experimental") {
                val entries = if (cmd == "1903") data else data.drop(2)
                for (record in entries.chunked(8)) {
                    val code = record.take(6)
                    if (code in setOf("000000","FFFFFF")) continue
                    if (codes.size >= 8 && code !in codes) continue
                    codes += code
                    followups += "1904${code}FF"
                    followups += "1906${code}FF"
                    followups += "1909$code"
                }
            }
            return rows
        }
        if (data.isNullOrEmpty()) return unavailable("Missing, wrong or incomplete reply")
        if (cmd in olderFaults || cmd in olderIdentification) return olderRecords(cmd,data,source)
        val bytes = data.chunked(2).map { it.toInt(16) }
        if (header != "7E0" && key in moduleFields) {
            // Only follow up modules that answered with the correct service, ID and source.
            followups += listOf("1901FF","1902FF","22F187","22F189","22F191")
        }
        if (service in setOf("01","02","06","09")) {
            val id = cmd.substring(2,4).toInt(16)
            if (id % 32 == 0) {
                if (data.length != 8) return unavailable("Invalid support map")
                val mask = data.toLong(16)
                if (service == "01") pages += id
                for (bit in 1..32) {
                    val next = id + bit
                    if (mask and (1L shl (32-bit)) == 0L || next > 255) continue
                    when (service) {
                        "01" -> {
                            advertised += next
                            if (next > 0x64) followups += "01" + hex(next)
                        }
                        "02" -> followups += "02" + hex(next) + "00"
                        "06" -> followups += "06" + hex(next)
                        "09" -> if (next == 8 || next == 11 || bit == 32) followups += "09" + hex(next)
                    }
                }
                return listOf(Reading("$service support ${hex(id)}", source, data, "bitmap"))
            }
            if (service == "01") {
                if (id > 0x64) return listOf(Reading("Advertised PID ${hex(id)}",source,data,"hex","unscaled"))
                val values = standardPid(id, data, source)
                if (active != Experiment.Standard || id in advertised || (id-1)/32*32 !in pages) return values
                val usable = values.any { it.quality in setOf("valid","unscaled") }
                if (usable) additional += cmd
                return values.map { if (it.quality in setOf("valid","unscaled"))
                    it.copy(quality = "unadvertised-${it.quality}") else it }
            }
            if (service == "02" && id <= 0x64) return standardPid(id, data, source)
            if (cmd == "0908" || cmd == "090B") {
                if (data.length < 6 || (data.length - 2) % 4 != 0) return unavailable("Incomplete tracking data")
                val labels = listOf("Monitoring conditions","Ignition cycles")
                return data.drop(2).chunked(4).mapIndexed { i, n ->
                    Reading(labels.getOrNull(i) ?: "Tracking counter ${i+1}", source, n.toInt(16).toString(), "count", "unscaled")
                }
            }
        }
        if (service in setOf("03","07","0A","09","02"))
            return diagnosticReadings(cmd, raw).filter { it.source == source }.ifEmpty { unavailable("Incomplete reply") }
        if (cmd in identifiers) {
            val ascii = bytes.dropLastWhile { it == 0 || it == 255 }
            val text = if (ascii.isNotEmpty() && ascii.all { it in 32..126 })
                ascii.map { it.toChar() }.joinToString("").trim() else ""
            return listOf(Reading(identifiers.getValue(cmd), source, text.ifBlank { "Hex $data" }, "", "experimental"))
        }
        val fields = moduleFields[key] ?: if (header == "7E0") Definitions.eon.fields[cmd] else null
        val values = when {
            service == "06" -> monitorTests(cmd.drop(2), data, source)
            bytes.all { it == 255 } || bytes.all { it == 0 } -> unavailable("Blank block")
            header == "7E0" && cmd in observedBlocks -> eonFields(cmd,bytes)
            header == "7E0" && (cmd in otherEngineReads || (extended && cmd in extendedReads)) -> olderRecords(cmd,data,source)
            else -> fields.orEmpty().mapNotNull { it.decode(bytes, source) }
        }.ifEmpty { unavailable("No matching fields") }
        current[key] = data
        val old = previous[key] ?: return values
        return values + Reading("Byte changes vs previous", source, differences(old, data), "", "comparison")
    }

    fun capture(stopped: () -> Boolean, ask: (String) -> Transaction): String {
        val details = StringBuilder()
        val overview = StringBuilder()
        val found = mutableListOf<String>()
        val outcomes = linkedMapOf<String,Int>()
        var total = 0
        var usable = 0
        val groups = if (test == Experiment.All)
            Experiment.entries.filterNot { it == Experiment.All || it == Experiment.Oxygen }
            else listOf(test)
        fun report(reason: String) = buildString {
            appendLine("$reason · ${test.title} · $usable/$total data replies")
            appendLine("Counts include experimental and raw values. Missing replies are inconclusive.")
            if (extended) {
                appendLine("Extra engine reads · ${outcomes.values.sum()}/${extendedReads.size} attempted")
                appendLine("Nonblank unmapped replies · ${found.joinToString().ifEmpty { "none" }}")
                appendLine(outcomes.entries.joinToString { "${it.key} ${it.value}" })
            }
            append(overview)
            if (additional.isNotEmpty()) appendLine("Unadvertised responses · ${additional.joinToString()}")
            if (codes.size >= 8) appendLine("Extended detail limited to eight DTCs.")
            appendLine("Experimental · unverified on Eon. Zero may be padding.")
            append(details)
        }
        fun read(cmd: String): Transaction {
            val tx = ask(cmd)
            if (cmd.startsWith("AT") || cmd == "010D" && active != Experiment.Standard) return tx
            val extra = extended && active == Experiment.Legacy && cmd in extendedReads
            if (extra) {
                val quality = tx.samples.firstOrNull()?.quality ?: "Missing"
                if (quality == "unscaled") found += cmd
                outcomes[quality] = (outcomes[quality] ?: 0) + 1
            }
            details.appendLine("\n$stage · $cmd")
            for (s in tx.samples) {
                val private = extra || cmd in privateCommands
                if (s.quality == "legacy-unverified") {
                    if (s === tx.samples.first()) details.appendLine("Legacy fields retained in CSV · unverified")
                    continue
                }
                val value = if (private && s.value.isNotBlank()) "Private · see CSV" else s.value
                details.appendLine(if (value.isBlank()) s.quality else "${s.signal}  $value ${s.unit} [${s.quality}]")
            }
            return tx
        }
        fun adapter(cmd: String) = read(cmd).samples.singleOrNull()?.value?.uppercase()
        fun parked() = replyData(read("010D").raw, "7E8", "410D") == "00"
        if (adapter("ATDPN") !in setOf("6","A6")) return report("Requires CAN protocol 6")
        if (stopped()) return report("Stopped")
        val cal = read("0904").samples.singleOrNull { it.source == "7E8" }
        if (cal?.value != Definitions.EON_CAL) return report("Calibration missing or different")
        if (stopped()) return report("Stopped")
        if (!parked()) return report("Requires zero speed from 7E8")
        if (test == Experiment.All) {
            for (cmd in listOf("ATI","AT@1","ATDP","ATIGN","ATCS","ATRV")) {
                if (stopped()) return report("Stopped")
                adapter(cmd)
            }
        }
        var addressed = false
        var filtered = false
        var manualFlow = false
        fun restore() {
            if (!addressed) return
            if (manualFlow && adapter("ATFCSM0") != "OK") throw IOException("Flow reset failed")
            manualFlow = false
            if (filtered && adapter("ATAR") != "OK") throw IOException("Receive reset failed")
            filtered = false
            if (adapter("ATSH7DF") != "OK") throw IOException("Header reset failed")
            addressed = false
            header = "7E0"
        }
        fun select(address: String): Boolean {
            header = address
            if (addressed && address == "7E0") return true
            addressed = true
            if (adapter("ATSH$address") != "OK") return false
            if (address == "7E0") return true
            filtered = adapter("ATCRA" + hex(address.toInt(16)+8)) == "OK"
            if (!filtered) return false
            if (address in setOf("7C6","770","7B3") && !stopped()) {
                if (adapter("ATFCSH$address") == "OK" && adapter("ATFCSD300000") == "OK") {
                    manualFlow = true
                    if (adapter("ATFCSM1") != "OK") return false
                }
            }
            return true
        }
        try {
            for (group in groups) {
                active = group
                for (address in group.headers) {
                    var attempted = 0
                    var decoded = 0
                    val pending = ArrayDeque(group.commands(address))
                    if (extended && group == Experiment.Legacy) pending.addAll(extendedReads)
                    val queued = pending.toMutableSet()
                    followups.clear()
                    while (pending.isNotEmpty()) {
                        if (stopped()) return report("Stopped")
                        if (!parked()) return report("Speed unknown or vehicle moving")
                        if (stopped()) return report("Stopped")
                        if (!select(address)) {
                            overview.appendLine("${group.title} $address · adapter refused setup")
                            restore()
                            break
                        }
                        reference.clear()
                        val refs = if (group == Experiment.Engine)
                            listOf("010C","010B","0105","010F","0142","0106","0133","0104") else emptyList()
                        val batch = List(minOf(5,pending.size)) { pending.removeFirst() }
                        val sequence = if (group == Experiment.Compare) batch.flatMap { block ->
                            comparisonRefs.getValue(block) + block
                        } else refs + batch
                        for (cmd in sequence) {
                            if (stopped()) return report("Stopped")
                            val tx = read(cmd)
                            if (cmd in batch) {
                                attempted++
                                total++
                                if (tx.samples.any { it.value.isNotBlank() && it.quality !in setOf("comparison","legacy-unverified") }) {
                                    decoded++
                                    usable++
                                }
                            }
                            if (tx.samples.any { "ERROR" in it.quality || "FULL" in it.quality ||
                                    it.quality in setOf("STOPPED","UNABLE TO CONNECT","Negative response 0x78") })
                                return report("Interrupted at $cmd")
                        }
                        for (cmd in followups) if (queued.add(cmd)) pending.addLast(cmd)
                        followups.clear()
                        if (address != "7E0") restore()
                    }
                    overview.appendLine("${group.title} $address · $decoded/$attempted")
                }
                restore()
            }
        } finally {
            restore()
        }
        finished = !stopped()
        return report(if (finished) "Finished" else "Stopped")
    }
}

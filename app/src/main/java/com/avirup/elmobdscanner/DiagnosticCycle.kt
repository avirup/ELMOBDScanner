package com.avirup.elmobdscanner

// References only. Readings, vehicle identifiers and raw replies stay in the recordings.
internal data class DiagnosticCycle(val before: String, val drive: String = "", val after: String = "",
                                    val additional: Map<String,String> = emptyMap()) {
    fun encode() = files.joinToString("|") + "#" + additional.entries.joinToString(",") { "${it.key}:${it.value}" }
    val files get() = listOf(before, drive, after).filter(String::isNotEmpty)
    val complete get() = after.isNotEmpty()

    companion object {
        fun restore(saved: String?, available: List<String>): DiagnosticCycle? {
            if (saved == null) return null
            val parts = saved.substringBefore('#').split('|')
            // Never accept arbitrary adapter commands from stored preferences.
            val extra = saved.substringAfter('#', "").split(',').mapNotNull { item ->
                val cmd = item.substringBefore(':')
                val ecu = item.substringAfter(':')
                if (cmd.matches(Regex("01[0-9A-F]{2}")) && cmd.drop(2).toInt(16) in 1..0x64 &&
                    cmd !in setOf("0101","0102","010C","010D","0120","0140","0160") &&
                    ecu.matches(Regex("7E[89A-F]|18DAF1[0-9A-F]{2}"))) cmd to ecu else null
            }.toMap()
            if (parts.size !in 1..3 || parts.any { it !in available }) return null
            if (!parts.first().endsWith("-before.csv") ||
                (parts.size >= 2 && !isTrip(parts[1])) ||
                (parts.size == 3 && !parts.last().endsWith("-after.csv"))) return null
            return DiagnosticCycle(parts.first(), parts.getOrNull(1).orEmpty(), parts.getOrNull(2).orEmpty(), extra)
        }
    }
}

internal fun surveyReading(command: String, raw: String): List<Reading> {
    if (command in measurements) return readings(command, raw)
    val pid = command.drop(2).toInt(16)
    val prefix = "41" + hex(pid)
    val fields = payloads(raw, prefix).flatMap { (source, body) ->
        if (pid <= 0x64) standardPid(pid, body.drop(4), source)
        else listOf(Reading("PID " + hex(pid), source, body.drop(4), "hex", "unscaled"))
    }
    return fields.ifEmpty {
        listOf(Reading(extraPids[pid] ?: command, "Unknown", "", "",
            if (raw.trim().equals("NO DATA", true)) "NO DATA" else "Unavailable or incomplete"))
    }
}

internal data class ParkedReport(val text: String, val complete: Boolean, val additional: Map<String,String>)

// This path sends standard read services only. Manufacturer work has its own
// identity checks and must be requested separately.
internal fun parkedReport(before: Boolean, advertised: Set<Int>, candidates: Boolean,
                          stopped: () -> Boolean, request: (String) -> Transaction): ParkedReport {
    val details = StringBuilder()
    val verified = linkedSetOf<String>()
    val extra = linkedSetOf<String>()
    val rawOnly = mutableListOf<String>()
    val missing = mutableListOf<String>()
    val additional = linkedMapOf<String,String>()
    var remaining = 0
    var speedSource: String? = null
    var reason: String? = null
    fun stationary(): Boolean {
        if (stopped()) return false
        val sample = request("010D").samples.singleOrNull()
        if (sample == null || sample.quality != "valid" || sample.value.toDoubleOrNull() != 0.0 ||
            (speedSource != null && sample.source != speedSource)) {
            reason = "Stopped · speed unavailable, ambiguous or vehicle moving"
            return false
        }
        speedSource = sample.source
        remaining = 6
        return true
    }
    fun capture(cmd: String): String {
        if (reason != null || stopped()) return ""
        if (remaining == 0 && (!stationary() || stopped())) return ""
        remaining--
        val tx = request(cmd)
        for (s in tx.samples) {
            details.appendLine().appendLine("$cmd · ${s.signal} · ${s.source}")
            details.appendLine(if (s.quality == "valid") listOf(s.value,s.unit).filter { it.isNotEmpty() }.joinToString(" ")
                else listOf(s.quality,s.value).filter { it.isNotEmpty() }.joinToString(" · "))
        }
        if (cmd.startsWith("01")) {
            val id = cmd.drop(2).toInt(16)
            when {
                tx.samples.any { it.quality == "valid" } -> if (id in advertised) verified.add(cmd) else extra.add(cmd)
                tx.samples.any { it.quality == "unscaled" } -> rawOnly.add(cmd)
                else -> missing.add(cmd)
            }
        }
        return tx.raw.removeSuffix(">")
    }
    if (stationary()) {
        capture("0101")
        snapshot(before, { stopped() || reason != null }, ::capture)
        val probe = if (before && candidates) (1..0x64).filter { it % 32 != 0 } else emptyList()
        for (id in (advertised.sorted() + probe).distinct()) {
            if (reason != null || stopped()) break
            if (id == 1 || id == 13) continue
            val cmd = "01" + hex(id)
            val first = capture(cmd)
            if (before && id <= 0x64 && id != 2 && id != 12 && (id !in advertised || id !in names)) {
                fun confirmed(raw: String) = labMessage(raw)?.first == speedSource &&
                    surveyReading(cmd, raw).firstOrNull()?.quality == "valid"
                if (confirmed(first) && confirmed(capture(cmd))) additional[cmd] = requireNotNull(speedSource)
            }
        }
        if (reason == null && stationary()) verified.add("010D")
    }
    if (stopped()) reason = "Stopped early"
    val text = buildString {
        appendLine(reason ?: "Scan complete")
        if (additional.isNotEmpty()) appendLine("Repeated replies for diagnostic drive · " + additional.keys.joinToString())
        appendLine("Advertised with decoded replies · ${verified.size}")
        appendLine(verified.joinToString())
        if (extra.isNotEmpty()) appendLine("Unadvertised replies · diagnostics only\n" + extra.joinToString())
        if (rawOnly.isNotEmpty()) appendLine("Raw only\n" + rawOnly.joinToString())
        val intermittent = missing.filter { it in verified || it in extra }
        if (intermittent.isNotEmpty()) appendLine("Inconsistent replies\n" + intermittent.joinToString())
        val unavailable = missing - intermittent.toSet()
        if (unavailable.isNotEmpty()) appendLine("No usable reply this scan\n" + unavailable.joinToString())
        append(details)
    }
    return ParkedReport(text, reason == null, additional)
}

// Match each result to its own ECU. Never turn a missing reply into "0 codes".
internal fun compareScans(before: String, after: String): String {
    fun rows(text: String): Map<String,String> = text.split("\n\n").mapNotNull { block ->
        val key = block.substringBefore('\n')
        val value = block.substringAfter('\n',"").lineSequence().first().trim()
        if (key.substringBefore(" · ") !in setOf("03","07","0A","0101","0142","ATRV") ||
            !key.contains(" · ") || value.isEmpty()) null else key to value
    }.toMap()
    val a = rows(before)
    val b = rows(after)
    return buildString {
        appendLine("Before → after")
        for (key in a.keys + b.keys) {
            val first = a[key] ?: "Unavailable"
            val last = b[key] ?: "Unavailable"
            appendLine("${key.substringAfter(" · ")}  $first → $last")
        }
    }
}

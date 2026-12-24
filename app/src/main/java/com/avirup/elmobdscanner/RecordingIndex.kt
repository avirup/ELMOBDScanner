package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.TestMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val localStamp = DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm:ss").withZone(ZoneId.systemDefault())

internal fun stamp(name: String): String = runCatching {
    val utc = name.substringAfter("-").substringBefore("Z")
    localStamp.format(Instant.parse(utc.substringBefore('T') + "T" + utc.substringAfter('T').replace('-', ':') + "Z"))
}.getOrDefault(name)

internal fun sessionTitle(name: String): String {
    if (name.startsWith("Phone-")) return "Phone sensors"
    if (name.endsWith("Z.csv")) return "Live recording"
    val suffix = name.removeSuffix(".csv").substringAfter("Z-")
    return when (suffix) {
        "Driving" -> "Drive"
        "faults" -> "Fault scan"
        "before" -> "Before drive"
        "after" -> "After drive"
        "combined-tests" -> "Polling tests and ECU survey"
        "polling-tests" -> "Polling tests"
        "verification" -> "Polling verification"
        "research" -> "Research benchmark"
        "optimizer" -> "Polling optimization"
        "benchmark" -> "Sampling benchmark"
        else -> {
            val id = suffix.removePrefix("hyundai-").removePrefix("test-").substringBefore('_')
            val label = if (isVehicleTest(name)) TestMode.entries.find { it.name == id }?.label ?: "Parked check" else when (id) {
                "All" -> "Full ECU survey"
                "Markers" -> "Parked recording"
                else -> Experiment.entries.find { it.name == id }?.title
                    ?: Profile.entries.find { it.name == id }?.title ?: id
            }
            listOf(label, suffix.substringAfter('_', "").replace('_', ' ')).filter { it.isNotBlank() }.joinToString(" · ")
        }
    }
}

internal data class Recording(val name: String, val parts: List<RecordingPart>,
                             val limited: List<RecordingPart>, val duration: String?,
                             val diagnostic: Boolean = false) {
    val category = if (isTrip(name)) "Drives" else "Diagnostics"
    val date = stamp(name).substringBefore(" · ")
    val time = stamp(name).substringAfter(" · ")
    val bytes = parts.sumOf { it.bytes }
    val hasGps = parts.any { it.file.exportName.endsWith("-gps.csv") }
    val hasMotion = parts.any { it.file.isMotionLog() }

    // Only explicit links written by the guided after-scan can join recordings.
    // Never pair by date, adjacency or the current vehicle selection.
    fun linkedNames(known: Set<String>): List<String> {
        if (!name.endsWith("-after.csv")) return emptyList()
        val report = parts.firstOrNull { it.file.extension == "txt" }?.file ?: return emptyList()
        return runCatching {
            val header = report.bufferedReader().use { it.lineSequence().take(5).toList() }
            if (header.firstOrNull() != name) return emptyList()
            val before = header.getOrNull(2)?.removePrefix("Baseline · ") ?: return emptyList()
            val drive = header.getOrNull(3)?.removePrefix("Drive · ") ?: return emptyList()
            if (!before.endsWith("-before.csv") || !isTrip(drive) || before !in known || drive !in known)
                return emptyList()
            listOf(before, drive, name)
        }.getOrDefault(emptyList())
    }
}

internal class RecordingIndex(val recordings: List<Recording>) {
    private val byName = recordings.associateBy { it.name }
    private val groups = mutableMapOf<String,List<Recording>>()
    init {
        for (r in recordings) {
            val ids = r.linkedNames(byName.keys)
            if (ids.isEmpty() || ids.any { it in groups }) continue
            val group = ids.map { byName.getValue(it) }
            ids.forEach { groups[it] = group }
        }
    }
    fun linked(name: String) = groups[name].orEmpty()
    fun rows(category: String, query: String, description: (Recording) -> String): List<Recording> {
        val term = query.trim()
        return recordings.filter { r ->
            val linked = linked(r.name)
            when {
                category == "Drives" -> isTrip(r.name) && description(r).contains(term,true)
                linked.isNotEmpty() -> linked.last() == r && ("Diagnostic drive".contains(term,true) ||
                    linked.any { description(it).contains(term,true) })
                else -> (category == "All" || category == r.category || category == "Diagnostics" && r.diagnostic) && description(r).contains(term,true)
            }
        }
    }
}

internal enum class ExportChoice(val label: String) {
    Main("Main CSV"), Reports("Reports"), NoPhone("Exclude phone data"), All("All files");

    fun select(parts: List<RecordingPart>, main: String) = parts.filter {
        when (this) {
            Main -> it.file.name == main
            Reports -> it.file.extension == "txt"
            NoPhone -> !it.file.isMotionLog() && !it.file.exportName.endsWith("-gps.csv")
            All -> true
        }
    }.map { it.file.name }
}

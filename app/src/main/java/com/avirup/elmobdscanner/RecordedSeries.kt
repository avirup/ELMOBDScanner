package com.avirup.elmobdscanner

import java.io.File

internal data class Channel(val command: String, val source: String, val signal: String,
                            val unit: String, val quality: String) {
    val label get() = "$signal · $command · $source"
}

internal data class Sample(val seconds: Float, val value: Double)
internal data class EventTime(val seconds: Float, val label: String)
internal class RecordedSeries(val duration: Float, val channels: Map<Channel, List<Sample>>,
                              val events: List<EventTime>, val summary: List<Pair<String,String>>)

internal fun loadSeries(file: File) = loadSeries(file, true)

internal fun loadSeries(file: File, includeChannels: Boolean): RecordedSeries {
    val channels = linkedMapOf<Channel, MutableList<Sample>>()
    var start = -1L
    var end = 0L
    val markers = File(file.parentFile?.parentFile, "diagnostic-reports/${file.nameWithoutExtension}-events.csv")
    val recorded = mutableListOf<Pair<Long,String>>()
    if (markers.isFile) markers.forEachLine {
        val fields = it.split(',', limit = 4)
        val time = fields.getOrNull(1)?.toLongOrNull()
        if (fields.size == 4 && time != null)
            recorded.add(time to fields[3].trim('"').replace("\"\"", "\""))
    }
    val interruptions = recorded.filter { it.second == "Scanner gap" }.map { it.first }.sorted()
    var gap = 0
    val inferred = mutableListOf<Pair<Long,String>>()
    val monitor = if (isTrip(file.name) || "-hyundai-Markers" in file.name || "Z-test-Markers" in file.name)
        DriveMonitor { ms, event -> inferred.add(ms to event) } else null
    // The meaning of this block is known for the Eon only. The same request can mean anything on another car.
    val eon = file.name.startsWith("Eon-")
    // Transaction writes the first ten fields before any multiline raw reply.
    file.forEachLine { line ->
        if (!line.hasSamplePrefix()) return@forEachLine
        val row = line.split("\",\"", limit = 11)
        if (row.size != 11) return@forEachLine
        val request = row[1].toLongOrNull() ?: return@forEachLine
        val response = row[2].toLongOrNull() ?: return@forEachLine
        if (start < 0) start = request
        if (response < end || response < start) return@forEachLine
        while (gap < interruptions.size && interruptions[gap] <= response) {
            monitor?.gap()
            gap++
        }
        if (end > 0 && response - end > 8000) monitor?.gap()
        end = response
        if (eon || row[4] != "2104") monitor?.accept(response, row[4], row[5], row[9], row[7])
        if (!includeChannels) return@forEachLine
        if (eon && monitor != null && row[4] == "2104" && row[5] == "7E8" && row[9] == "unscaled") {
            val state = accessoryState(flagByte(row[7])) ?: return@forEachLine
            for ((signal, active) in listOf("AC activity" to state.ac, "Cooling fan" to state.fan)) {
                val channel = Channel("2104", "7E8", signal, "0/1", "inferred")
                channels.getOrPut(channel) { mutableListOf() }.add(Sample((response - start) / 1000f, if (active) 1.0 else 0.0))
            }
        }
        if (!(row[4] in calculated && row[9] == "derived") && row[9] != "estimated" && row[9] != "valid" && row[9] != "experimental" && row[9] != "legacy-unverified") return@forEachLine
        val value = row[7].toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@forEachLine
        val definition = recordedDefinition(row[4],row[6])
        val key = Channel(row[4], row[5], row[6], definition?.unit ?: row[8], row[9])
        channels.getOrPut(key) { mutableListOf() }.add(Sample((response - start) / 1000f, value))
    }
    val events = (recorded + inferred).distinct().filter { it.first in start..end }
        .sortedBy { it.first }.map { EventTime((it.first - start) / 1000f, it.second) }
    return RecordedSeries(((end - start) / 1000f).coerceAtLeast(0.01f), channels, events,
        monitor?.summary().orEmpty())
}

internal fun List<Sample>.window(range: ClosedFloatingPointRange<Float>): List<Sample> {
    fun bound(time: Float, inclusive: Boolean): Int {
        var left = 0
        var right = size
        while (left < right) {
            val mid = (left + right) ushr 1
            val t = get(mid).seconds
            if (t < time || (inclusive && t == time)) left = mid + 1 else right = mid
        }
        return left
    }
    return subList(bound(range.start, false), bound(range.endInclusive, true))
}

internal fun List<Sample>.medianValue(): Double? {
    if (isEmpty()) return null
    val sorted = DoubleArray(size) { get(it).value }.apply { sort() }
    return (sorted[(size - 1) / 2] + sorted[size / 2]) / 2
}

internal fun List<Sample>.nearest(time: Float): Sample? {
    if (isEmpty()) return null
    if (time <= first().seconds) return first()
    if (time >= last().seconds) return last()
    val i = binarySearchBy(time) { it.seconds }
    if (i >= 0) return get(i)
    val next = -i - 1
    return if (time - get(next - 1).seconds < get(next).seconds - time) get(next - 1) else get(next)
}

// Anchor zoom at the cursor, clamping each comparison trace to its own recording.
internal fun zoomWindow(start: Float, end: Float, duration: Float, offset: Float, scale: Float): ClosedFloatingPointRange<Float> {
    val length = end - start
    val width = (length * scale).coerceIn(minOf(1f, length), duration)
    val focus = offset.coerceIn(0f, length)
    val left = (start + focus - width * (focus / length)).coerceIn(0f, duration - width)
    return left..minOf(duration, left + width)
}

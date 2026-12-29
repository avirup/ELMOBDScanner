package com.avirup.elmobd.recording

internal const val DISTANCE_BREAK = 5000L

private fun ReadingRow.follows(previous: ReadingRow, longest: Long) =
    !gap && connection == previous.connection && time - previous.time in 0..longest

internal class Distance {
    private var previous: ReadingRow? = null
    var km = 0.0
        private set
    var covered = 0L
        private set
    val average get() = km * 3600000 / covered

    fun add(row: ReadingRow) {
        val before = previous
        previous = row.takeIf { it.value != null }
        if (before == null || row.value == null || !row.follows(before, DISTANCE_BREAK)) return
        val ms = row.time - before.time
        covered += ms
        km += (before.value!! + row.value) * ms / 7200000
    }
}

internal data class PlotPoint(val time: Long, val value: Double, val segment: Long)

// Preserve peaks and breaks while bounding the number of points drawn on a long trip.
// "longest" depends on the reading, because slow ones are recorded only every 10 or 60 seconds. See tripBreak.
internal class Plot(val start: Long, val end: Long, private val longest: Long, buckets: Int = 600) {
    private val bins = Array(buckets) { Bin() }
    private class Bin {
        var low: PlotPoint? = null
        var high: PlotPoint? = null
    }
    private var previous: ReadingRow? = null
    private var segment = 0L

    fun add(row: ReadingRow) {
        if (row.time !in start..end) return
        if (previous?.let { row.follows(it, longest) } != true) segment++
        previous = row.takeIf { row.value != null }
        val point = PlotPoint(row.time, row.value ?: return, segment)
        val bin = bins[((row.time - start) * bins.size / (end - start + 1)).toInt()]
        if (point.value < (bin.low?.value ?: Double.POSITIVE_INFINITY)) bin.low = point
        if (point.value >= (bin.high?.value ?: Double.NEGATIVE_INFINITY)) bin.high = point
    }

    fun points() = bins.flatMap { listOfNotNull(it.low, it.high).distinct().sortedBy { p -> p.time } }
}

package com.avirup.elmobd.recording

import com.avirup.elmobd.engine.tripBreak
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// A fixed number of time buckets gives a primary-key range even if timestamps arrive out of order.
internal class GraphIndex(private val duration: Long) {
    private val first = LongArray(600) { Long.MAX_VALUE }
    private val last = LongArray(first.size) { Long.MIN_VALUE }
    private fun bin(time: Long) = (time.coerceIn(0, duration) * first.size / (duration + 1)).toInt()

    fun add(time: Long, seq: Long) {
        val i = bin(time)
        first[i] = minOf(first[i], seq)
        last[i] = maxOf(last[i], seq)
    }

    fun range(start: Long, end: Long): LongRange {
        val bins = bin(start)..bin(end)
        return bins.minOf { first[it] }..bins.maxOf { last[it] }
    }
}

// Deterministic reservoir sampling gives late intervals the same chance as early ones.
internal class Cadence {
    private val random = Random(0)
    private val waits = LongArray(257)
    private var count = 0
    private var previous: ReadingRow? = null

    fun add(row: ReadingRow) {
        val last = previous
        previous = row.takeIf { it.value != null }
        if (last == null || previous == null || row.gap || row.connection != last.connection || row.time <= last.time) return
        count++
        val index = if (count <= waits.size) count - 1 else random.nextInt(count)
        if (index < waits.size) waits[index] = row.time - last.time
    }

    fun limit(signal: Signal) = tripBreak(signal.field, signal.standard,
        waits.take(minOf(count, waits.size)).map { it.milliseconds }).inWholeMilliseconds
}

internal data class GraphWindow(val sequence: LongRange, val start: Long, val end: Long)

// One cache per review. A cancelled scan never replaces a complete index.
internal class TripGraphs(private val history: TripHistory, private val trip: Journey) {
    private val cache = LinkedHashMap<Long, Pair<GraphIndex, Long>>(8, 0.75f, true)

    suspend fun points(signal: Signal, start: Long, end: Long): List<PlotPoint> {
        val context = currentCoroutineContext()
        val (index, limit) = synchronized(cache) { cache[signal.key] } ?: run {
            val index = GraphIndex(maxOf(trip.elapsed, trip.duration))
            val cadence = Cadence()
            history.rows(trip, signal) {
                context.ensureActive()
                index.add(it.time, it.seq)
                cadence.add(it)
            }
            context.ensureActive()
            val entry = index to cadence.limit(signal)
            synchronized(cache) {
                cache[signal.key] = entry
                if (cache.size > 8) cache.remove(cache.keys.first())
            }
            entry
        }
        val range = index.range(start, end)
        if (range.isEmpty()) return emptyList()
        val plot = Plot(start, end, limit)
        history.rows(trip, signal, GraphWindow(range, start, end)) {
            context.ensureActive()
            plot.add(it)
        }
        return plot.points()
    }
}

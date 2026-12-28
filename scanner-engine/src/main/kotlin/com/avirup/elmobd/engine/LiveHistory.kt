package com.avirup.elmobd.engine

import com.avirup.elmobd.core.VehicleScope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

// One number as it arrived. "joined" means that nothing is missing between it and the point before.
class HistoryPoint(val at: Duration, val value: Double, val joined: Boolean)

// The last minutes of every number of one car. It outlives screens and connections, and is never saved.
class LiveHistory internal constructor(time: TimeSource) {
    private class Track {
        val points = ArrayDeque<HistoryPoint>()
        // When the last point becomes old. Null after a cut.
        var until: Duration? = null
    }

    private val start = time.markNow()
    private val tracks = mutableMapOf<ValueKey, Track>()
    private var car: VehicleScope? = null

    // The clock of all points. A change of the phone's time cannot bend a graph.
    val now: Duration get() = start.elapsedNow()

    // Another car starts empty.
    @Synchronized internal fun follow(vehicle: VehicleScope) {
        if (vehicle === car) return
        car = vehicle
        tracks.clear()
    }

    // "lasts" is how long this point counts as current.
    @Synchronized internal fun add(vehicle: VehicleScope, key: ValueKey, value: Double, at: Duration, lasts: Duration) {
        // A late reply of the previous car.
        if (vehicle !== car) return
        val track = tracks.getOrPut(key) { Track() }
        val points = track.points
        points.addLast(HistoryPoint(at, value, track.until.let { it != null && at < it }))
        track.until = at + lasts
        while (points.size > POINTS || at - points.first().at > SPAN) points.removeFirst()
    }

    // The next point starts a new line.
    @Synchronized internal fun cut(vehicle: VehicleScope, key: ValueKey? = null) {
        if (vehicle !== car) return
        if (key == null) tracks.values.forEach { it.until = null } else tracks[key]?.until = null
    }

    // A copy, oldest first. The key needs its actual ECU, as in Reading.capability.
    @Synchronized fun points(key: ValueKey, last: Duration = SPAN): List<HistoryPoint> {
        val from = now - minOf(last, SPAN)
        return tracks[key]?.points.orEmpty().filter { it.at >= from }
    }

    companion object {
        val SPAN = 5.minutes
        private const val POINTS = 1200
    }
}

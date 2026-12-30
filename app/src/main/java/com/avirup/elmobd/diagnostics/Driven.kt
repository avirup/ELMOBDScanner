package com.avirup.elmobd.diagnostics

import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.recording.TripHistory
import com.avirup.elmobd.ui.fixed
import com.avirup.elmobd.ui.whole

// The recorded trips of one car in a span of time. "km" is null when no trip had a usable speed, and "whole" is false
// when only some had one.
internal class Driven(val trips: Int, val km: Double?, val whole: Boolean)

// Reads the disk. Null when the trips could not be read, which does not mean that there were none.
internal fun driven(history: TripHistory, carId: String?, from: Long, to: Long): Driven? = if (carId == null) null else runCatching {
    val trips = history.list(carId, from..to)
    val distances = trips.map { trip -> runCatching { history.distance(trip, history.signals(trip)) }.getOrNull()?.km }
    Driven(trips.size, distances.filterNotNull().takeIf { it.isNotEmpty() }?.sum(), null !in distances)
}.getOrNull()

internal fun words(driven: Driven): String {
    val trips = if (driven.trips == 0) "no recorded trip" else if (driven.trips == 1) "1 trip" else "${whole(driven.trips)} trips"
    val km = driven.km ?: return trips
    return "$trips, ${if (driven.whole) "" else "at least "}${km.fixed(if (km < 10) 1 else 0)} km"
}

internal fun since(before: DiagnosticScan, driven: Driven?) = listOfNotNull(day(before.at), driven?.let { words(it) }).joinToString(" · ")

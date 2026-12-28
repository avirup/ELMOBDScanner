package com.avirup.elmobd.recording

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripOutcome
import com.avirup.elmobd.engine.tripBreak
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal data class Journey(
    val key: Long, val id: String, val car: String?, val name: String, val started: Long,
    val duration: Long, val elapsed: Long, val reason: TripEnd, val samples: Long, val gaps: Long,
    val main: String?, val note: String
)

// One reading of one ECU. A reconnect can save it again as another channel, so "parts" holds all of them.
internal data class Signal(val key: Long, val ecu: String, val field: String, val name: String,
                           val unit: String, val numeric: Boolean, val confirmed: Boolean,
                           val parts: List<Long> = listOf(key), val standard: Boolean = true,
                           val labels: Labels = Labels()) {
    val label get() = "$name · $ecu" + if (confirmed) "" else " · unconfirmed"
}

internal data class ReadingRow(val time: Long, val connection: Long, val channel: Long,
                               val value: Double?, val outcome: TripOutcome, val gap: Boolean)

// Every operation gets its own read snapshot. The recorder alone opens and migrates the database.
internal class TripHistory(private val file: File) {
    private fun <T> read(action: (SQLiteConnection) -> T): T {
        check(file.isFile)
        return BundledSQLiteDriver().open(file.absolutePath).use { db ->
            db.prepare("PRAGMA query_only=ON").use { it.step() }
            db.prepare("BEGIN").use { it.step() }
            action(db)
        }
    }

    fun list() = read { db ->
        db.prepare("""SELECT trip,id,car,name,started,duration,elapsed,reason,values_saved,
            (SELECT count(*) FROM events WHERE trip=trips.trip AND kind='Gap'),main_ecu,note
            FROM trips WHERE reason IS NOT NULL ORDER BY started DESC,trip DESC""").use { row ->
            buildList {
                while (row.step()) add(Journey(row.getLong(0), row.getText(1), row.optional(2), row.getText(3),
                    row.getLong(4), row.getLong(5), row.getLong(6), TripEnd.valueOf(row.getText(7)),
                    row.getLong(8), row.getLong(9), row.optional(10), row.getText(11)))
            }
        }
    }

    // SQLite retains freed pages for reuse. Report occupied pages rather than the file length.
    fun storage(): Long = read { db ->
        fun number(sql: String) = db.prepare(sql).use { check(it.step()); it.getLong(0) }
        (number("PRAGMA page_count") - number("PRAGMA freelist_count")) * number("PRAGMA page_size")
    }

    fun interruptions(trip: Journey) = read { db ->
        db.prepare("""SELECT at,kind FROM events JOIN trips USING(trip)
            WHERE trip=? AND id=? AND kind IN ('Gap','Resumed') ORDER BY seq""").use { row ->
            row.bindLong(1, trip.key)
            row.bindText(2, trip.id)
            buildList {
                while (row.step()) add(row.getLong(0) to (row.getText(1) == "Gap"))
            }
        }
    }

    private fun SQLiteStatement.optional(index: Int) = if (isNull(index)) null else getText(index)

    private fun SQLiteConnection.channels(trip: Journey) =
        prepare("""SELECT channel,ecu,field,channels.name,unit,type,confirmed,request,definition FROM channels JOIN trips USING(trip)
            WHERE trip=? AND id=? AND reason IS NOT NULL ORDER BY channels.name,channel""").use { row ->
            row.bindLong(1, trip.key)
            row.bindText(2, trip.id)
            // Join only what was asked and converted in the same way.
            val same = linkedMapOf<List<Any>, Signal>()
            while (row.step()) {
                val request = row.getText(7)
                val definition = row.getBlob(8)
                val signal = Signal(row.getLong(0), row.getText(1), row.getText(2), row.getText(3),
                    row.optional(4).orEmpty(), row.getText(5) == "number", row.getLong(6) == 1L,
                    standard = request.startsWith("01"),
                    labels = labels(definition))
                val key = listOf(signal.ecu, request, signal.field, signal.name, signal.confirmed, signal.unit, definition.toList())
                same[key] = same[key]?.let { it.copy(parts = it.parts + signal.key) } ?: signal
            }
            same.values.toList().also { check(it.isNotEmpty()) }
        }

    fun signals(trip: Journey) = read { it.channels(trip) }

    // Merge gap markers in sequence order, including short interruptions on the same connection.
    fun rows(trip: Journey, signal: Signal?, accept: (ReadingRow) -> Unit) = read { db ->
        val saved = db.channels(trip).flatMap { it.parts }
        check(signal == null || saved.containsAll(signal.parts))
        val filter = if (signal == null) "" else signal.parts.joinToString(",", " AND channel IN (", ")")
        db.prepare("SELECT seq FROM events WHERE trip=? AND kind='Gap' ORDER BY seq").use { gaps ->
            gaps.bindLong(1, trip.key)
            var more = gaps.step()
            db.prepare("""SELECT seq,received,connection,channel,value,outcome FROM samples
                WHERE trip=?$filter ORDER BY seq,channel""").use { row ->
                row.bindLong(1, trip.key)
                while (row.step()) {
                    var cut = false
                    while (more && gaps.getLong(0) <= row.getLong(0)) {
                        cut = true
                        more = gaps.step()
                    }
                    val state = TripOutcome.entries.first { it.code.toLong() == row.getLong(5) }
                    accept(ReadingRow(row.getLong(1), row.getLong(2), row.getLong(3),
                        if (state == TripOutcome.Value && !row.isNull(4)) row.getDouble(4) else null, state, cut))
                }
            }
        }
    }

    // How long this reading may be silent before its graph breaks.
    fun longest(trip: Journey, signal: Signal): Long {
        val waits = mutableListOf<Duration>()
        var previous: ReadingRow? = null
        rows(trip, signal) { row ->
            previous?.let { if (!row.gap && it.connection == row.connection) waits.add((row.time - it.time).milliseconds) }
            previous = row
        }
        return tripBreak(signal.field, signal.standard, waits).inWholeMilliseconds
    }

    fun distance(trip: Journey, signals: List<Signal>): Distance? {
        val speed = signals.singleOrNull { it.field == "vehicle.speed" && it.unit == "km/h" &&
            it.confirmed && (trip.main == null || trip.main == it.ecu) } ?: return null
        val meter = Distance()
        rows(trip, speed) { if (it.time <= trip.duration) meter.add(it) }
        return meter.takeIf { it.covered > 0 }
    }
}

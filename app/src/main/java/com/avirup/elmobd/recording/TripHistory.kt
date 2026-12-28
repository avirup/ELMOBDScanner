package com.avirup.elmobd.recording

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripOutcome
import java.io.File

internal data class Journey(
    val key: Long, val id: String, val car: String?, val name: String, val started: Long,
    val duration: Long, val elapsed: Long, val reason: TripEnd, val samples: Long, val gaps: Long,
    val main: String?, val note: String
)

internal data class Signal(val key: Long, val ecu: String, val field: String, val name: String,
                           val unit: String, val numeric: Boolean, val confirmed: Boolean) {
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
        prepare("""SELECT channel,ecu,field,channels.name,unit,type,confirmed FROM channels JOIN trips USING(trip)
            WHERE trip=? AND id=? AND reason IS NOT NULL ORDER BY channels.name,channel""").use { row ->
            row.bindLong(1, trip.key)
            row.bindText(2, trip.id)
            buildList {
                while (row.step()) add(Signal(row.getLong(0), row.getText(1), row.getText(2), row.getText(3),
                    row.optional(4).orEmpty(), row.getText(5) == "number", row.getLong(6) == 1L))
            }.also { check(it.isNotEmpty()) }
        }

    fun signals(trip: Journey) = read { it.channels(trip) }

    // Merge gap markers in sequence order, including short interruptions on the same connection.
    fun rows(trip: Journey, channel: Long?, accept: (ReadingRow) -> Unit) = read { db ->
        check(db.channels(trip).any { channel == null || it.key == channel })
        val filter = if (channel == null) "" else " AND channel=?"
        db.prepare("SELECT seq FROM events WHERE trip=? AND kind='Gap' ORDER BY seq").use { gaps ->
            gaps.bindLong(1, trip.key)
            var more = gaps.step()
            db.prepare("""SELECT seq,received,connection,channel,value,outcome FROM samples
                WHERE trip=?$filter ORDER BY seq,channel""").use { row ->
                row.bindLong(1, trip.key)
                if (channel != null) row.bindLong(2, channel)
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

    fun distance(trip: Journey, signals: List<Signal>): Distance? {
        val speed = signals.singleOrNull { it.field == "vehicle.speed" && it.unit == "km/h" &&
            it.confirmed && (trip.main == null || trip.main == it.ecu) } ?: return null
        val meter = Distance()
        rows(trip, speed.key) { if (it.time <= trip.duration) meter.add(it) }
        return meter.takeIf { it.covered > 0 }
    }
}

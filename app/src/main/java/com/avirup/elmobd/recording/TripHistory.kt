package com.avirup.elmobd.recording

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import com.avirup.elmobd.engine.PollingHealth
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripOutcome
import java.io.File
import com.avirup.elmobd.vehicles.FuelModel
import kotlinx.serialization.json.Json

internal data class Journey(
    val key: Long, val id: String, val car: String?, val name: String, val started: Long,
    val duration: Long, val elapsed: Long, val reason: TripEnd, val samples: Long, val gaps: Long,
    val main: String?, val note: String, val fuelModel: FuelModel? = null
)

// One reading of one ECU. A reconnect can save it again as another channel, so "parts" holds all of them.
internal data class Signal(val key: Long, val ecu: String, val field: String, val name: String,
                           val unit: String, val numeric: Boolean, val confirmed: Boolean,
                           val parts: List<Long> = listOf(key), val standard: Boolean = true,
                           val labels: Labels = Labels()) {
    val label get() = "$name · $ecu" + if (confirmed) "" else " · unconfirmed"
}

internal data class ReadingRow(val time: Long, val connection: Long, val channel: Long,
                               val value: Double?, val outcome: TripOutcome, val gap: Boolean, val seq: Long = 0)

// Every operation gets its own read snapshot. The recorder alone opens and migrates the database.
internal class TripHistory(private val file: File) {
    private fun <T> read(action: (SQLiteConnection) -> T): T = snapshot(file, action)

    fun summary(car: String) = read { db ->
        db.prepare("SELECT count(*),max(started) FROM trips WHERE car=? AND reason IS NOT NULL").use { row ->
            row.bindText(1, car)
            check(row.step())
            row.getLong(0).toInt() to if (row.isNull(1)) null else row.getLong(1)
        }
    }

    // Read the footer and the displayed trips from one snapshot. Garage has no storage footer.
    fun browse(car: String?) = read { db ->
        db.journeys(car, null) to if (car == null) db.storage() else 0L
    }

    fun list(car: String? = null, window: LongRange? = null) = read { it.journeys(car, window) }

    // Keep the started predicate directly on the indexed column. Bind all driver data.
    private fun SQLiteConnection.journeys(car: String?, window: LongRange?): List<Journey> {
        val vehicle = if (car == null) "" else " AND car=?"
        val dates = if (window == null) "" else " AND started BETWEEN ? AND ?"
        return prepare("""SELECT trip,id,car,name,started,duration,elapsed,reason,values_saved,
            (SELECT count(*) FROM events WHERE trip=trips.trip AND kind='Gap'),main_ecu,note,fuel_model
            FROM trips WHERE reason IS NOT NULL$vehicle$dates ORDER BY started DESC,trip DESC""").use { row ->
            var param = 1
            if (car != null) row.bindText(param++, car)
            if (window != null) {
                row.bindLong(param++, window.first)
                row.bindLong(param, window.last)
            }
            buildList {
                while (row.step()) add(Journey(row.getLong(0), row.getText(1), row.optional(2), row.getText(3),
                    row.getLong(4), row.getLong(5), row.getLong(6), TripEnd.valueOf(row.getText(7)),
                    row.getLong(8), row.getLong(9), row.optional(10), row.getText(11),
                    row.optional(12)?.let { runCatching { Json.decodeFromString<FuelModel>(it) }.getOrNull() }))
            }
        }
    }

    // SQLite retains freed pages for reuse. Report occupied pages rather than the file length.
    private fun SQLiteConnection.storage(): Long {
        fun number(sql: String) = prepare(sql).use { check(it.step()); it.getLong(0) }
        return (number("PRAGMA page_count") - number("PRAGMA freelist_count")) * number("PRAGMA page_size")
    }

    fun polling(trip: Journey, emit: (Long, Long, PollingHealth) -> Unit) = read { db ->
        db.prepare("""SELECT at,connection,active_ms,attempts,complete,delivered,retries,fallback_ms
            FROM polling JOIN trips USING(trip) WHERE trip=? AND id=? ORDER BY seq""").use { row ->
            row.bindLong(1, trip.key)
            row.bindText(2, trip.id)
            while (row.step()) emit(row.getLong(0), row.getLong(1), PollingHealth(row.getLong(2), row.getLong(3),
                row.getLong(4), row.getLong(5), row.getLong(6), row.getLong(7)))
        }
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
        prepare("""SELECT channel,ecu,field,channels.name,unit,type,confirmed,request,
            CASE WHEN length(definition) <= 1048576 THEN definition END FROM channels JOIN trips USING(trip)
            WHERE trip=? AND id=? AND reason IS NOT NULL ORDER BY channels.name,channel""").use { row ->
            row.bindLong(1, trip.key)
            row.bindText(2, trip.id)
            // Join only what was asked and converted in the same way.
            val same = linkedMapOf<List<Any>, Signal>()
            while (row.step()) {
                val request = row.getText(7)
                val definition = if (row.isNull(8)) null else row.getBlob(8)
                val numeric = row.getText(5) == "number"
                val signal = Signal(row.getLong(0), row.getText(1), row.getText(2), row.getText(3),
                    row.optional(4).orEmpty(), numeric, row.getLong(6) == 1L,
                    standard = request.startsWith("01"),
                    labels = if (numeric || definition == null) Labels() else labels(definition))
                val key = listOf(signal.ecu, request, signal.field, signal.name, signal.confirmed, signal.unit, numeric,
                    definition?.let { java.nio.ByteBuffer.wrap(it) } ?: signal.key)
                same[key] = same[key]?.let { it.copy(parts = it.parts + signal.key) } ?: signal
            }
            same.values.toList().also { check(it.isNotEmpty()) }
        }

    fun signals(trip: Journey) = read { it.channels(trip) }

    // Merge gap markers in sequence order, including short interruptions on the same connection.
    fun rows(trip: Journey, signal: Signal?, window: GraphWindow? = null, accept: (ReadingRow) -> Unit) =
        channelRows(trip, signal?.parts, window, accept)

    fun channelRows(trip: Journey, parts: List<Long>?, window: GraphWindow? = null, accept: (ReadingRow) -> Unit) = read { db ->
        db.prepare("SELECT 1 FROM trips WHERE trip=? AND id=? AND reason IS NOT NULL").use {
            it.bindLong(1, trip.key)
            it.bindText(2, trip.id)
            check(it.step())
        }
        val bounds = if (window == null) "" else " AND seq BETWEEN ? AND ? AND received BETWEEN ? AND ?"
        val filter = if (parts == null) "" else parts.joinToString(",", " AND channel IN (", ")")
        db.prepare("SELECT seq FROM events WHERE trip=? AND kind='Gap' ORDER BY seq").use { gaps ->
            gaps.bindLong(1, trip.key)
            var more = gaps.step()
            db.prepare("""SELECT seq,received,connection,channel,value,outcome,
                EXISTS(SELECT 1 FROM resumptions r WHERE r.trip=s.trip AND r.seq=s.seq AND r.channel=s.channel)
                FROM samples s WHERE trip=?$filter$bounds ORDER BY seq,channel""").use { row ->
                row.bindLong(1, trip.key)
                if (window != null) {
                    row.bindLong(2, window.sequence.first)
                    row.bindLong(3, window.sequence.last)
                    row.bindLong(4, window.start)
                    row.bindLong(5, window.end)
                }
                while (row.step()) {
                    var cut = row.getLong(6) != 0L
                    while (more && gaps.getLong(0) <= row.getLong(0)) {
                        cut = true
                        more = gaps.step()
                    }
                    val outcome = row.getLong(5)
                    val state = TripOutcome.entries.first { it.code.toLong() == outcome }
                    accept(ReadingRow(row.getLong(1), row.getLong(2), row.getLong(3),
                        if (state == TripOutcome.Value && !row.isNull(4)) row.getDouble(4) else null, state, cut, row.getLong(0)))
                }
            }
        }
    }

    fun distance(trip: Journey, signals: List<Signal>, sample: (ReadingRow) -> Unit = {}): Distance? {
        val speed = signals.singleOrNull { it.field == "vehicle.speed" && it.unit == "km/h" &&
            it.confirmed && (trip.main == null || trip.main == it.ecu) } ?: return null
        val meter = Distance()
        rows(trip, speed) { row ->
            if (row.time <= trip.duration) {
                meter.add(row)
                sample(row)
            }
        }
        return meter.takeIf { it.covered > 0 }
    }
}

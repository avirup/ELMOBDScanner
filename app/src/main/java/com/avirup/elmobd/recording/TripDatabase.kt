package com.avirup.elmobd.recording

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.engine.*
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Only TripSession's writer accesses this connection. A committed sequence covers all its rows.
internal class TripDatabase(private val file: File, private val build: Int) : TripStore, AutoCloseable {
    private lateinit var db: SQLiteConnection
    private var closed = false
    // The open trip. A short number, because every sample repeats it.
    private var trip = 0L
    private val channels = mutableMapOf<TripChannel, Long>()
    private val sources = mutableMapOf<Pair<String, String>, Long>()

    override fun freeBytes() = file.parentFile!!.usableSpace
    override fun close() {
        if (::db.isInitialized && !closed) db.close()
        closed = true
    }

    private fun execute(sql: String, vararg args: Any?) {
        db.prepare(sql).use { statement ->
            for ((offset, item) in args.withIndex()) {
                val i = offset + 1
                when (item) {
                    null -> statement.bindNull(i)
                    is String -> statement.bindText(i, item)
                    is ByteArray -> statement.bindBlob(i, item)
                    is Double -> statement.bindDouble(i, item)
                    is Number -> statement.bindLong(i, item.toLong())
                    else -> error("Unsupported trip field")
                }
            }
            statement.step()
        }
    }

    private fun number(sql: String) = db.prepare(sql).use { check(it.step()); it.getLong(0) }

    private fun transaction(action: () -> Unit) {
        execute("BEGIN IMMEDIATE")
        try {
            action()
            execute("COMMIT")
        } catch (failure: Exception) {
            runCatching { execute("ROLLBACK") }
            throw failure
        }
    }

    override fun recover(): TripSummary? = try {
        openAndRecover()
    } catch (failure: Exception) {
        close()
        throw failure
    }

    private fun openAndRecover(): TripSummary? {
        db = BundledSQLiteDriver().open(file.absolutePath)
        val version = try {
            number("PRAGMA user_version")
        } catch (failure: Exception) {
            // A malformed SQLite header is distinct from a transient open or I/O failure.
            if (file.length() in 1L..15L || file.length() >= 16 && file.inputStream().use { input ->
                    val bytes = ByteArray(16)
                    input.read(bytes) == 16 && bytes.decodeToString() != "SQLite format 3\u0000"
                }) damaged()
            throw failure
        }
        check(version in 0L..4L) { "Recordings require a newer app" }
        try {
            execute("PRAGMA foreign_keys=ON")
            execute("PRAGMA journal_mode=WAL")
            if (version < 3L) transaction {
                if (version == 0L) create()
                if (version < 2L) {
                    execute("ALTER TABLE trips ADD COLUMN main_ecu TEXT")
                    execute("ALTER TABLE trips ADD COLUMN note TEXT NOT NULL DEFAULT ''")
                    execute("CREATE INDEX trip_dates ON trips(started DESC)")
                }
                execute("DROP INDEX IF EXISTS channel_samples")
                execute("""CREATE TABLE resumptions(trip INTEGER REFERENCES trips(trip) ON DELETE CASCADE,
                    seq INTEGER, channel INTEGER, PRIMARY KEY(trip,seq,channel)) WITHOUT ROWID""")
                execute("PRAGMA user_version=3")
            }
            if (version < 4L) transaction {
                execute("ALTER TABLE trips ADD COLUMN fuel_model TEXT")
                execute("PRAGMA user_version=4")
            }
            // The check reads every trip, so it runs only after an interrupted one.
            if (number("SELECT count(*) FROM trips WHERE reason IS NULL") > 0) {
                if (!healthy()) damaged()
                interrupt()
            }
            return latest()
        } catch (failure: Exception) {
            if (failure.message.orEmpty().contains("malformed", ignoreCase = true)) damaged()
            throw failure
        }
    }

    private fun healthy() = db.prepare("PRAGMA quick_check").use { it.step() && it.getText(0) == "ok" }

    private fun interrupt() = transaction {
        execute("DELETE FROM trips WHERE reason IS NULL AND values_saved=0")
        execute("""INSERT INTO events(trip,seq,at,kind)
            SELECT trip,checkpoint+1,elapsed,'Interrupted' FROM trips WHERE reason IS NULL""")
        execute("UPDATE trips SET reason='Interrupted', duration=elapsed WHERE reason IS NULL")
    }

    private fun damaged(): Nothing {
        close()
        val target = File(file.parentFile, "trips-${System.currentTimeMillis()}.damaged")
        if (!file.renameTo(target)) throw IOException("Cannot open recordings. Original kept.")
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            File(file.path + suffix).renameTo(File(target.path + suffix))
        }
        throw IOException("Damaged recordings set aside. Restart the app.")
    }

    private fun create() {
        execute("""CREATE TABLE trips(trip INTEGER PRIMARY KEY, id TEXT UNIQUE, car TEXT, name TEXT, started INTEGER, build INTEGER,
            checkpoint INTEGER DEFAULT 0, elapsed INTEGER DEFAULT 0, duration INTEGER DEFAULT 0,
            values_saved INTEGER DEFAULT 0, reason TEXT)""")
        execute("""CREATE TABLE channels(trip INTEGER REFERENCES trips(trip) ON DELETE CASCADE, channel INTEGER,
            ecu TEXT, protocol TEXT, request TEXT, field TEXT, name TEXT, unit TEXT, type TEXT, source TEXT,
            confirmed INTEGER, file_id TEXT, version INTEGER, definition BLOB, PRIMARY KEY(trip,channel))""")
        execute("""CREATE TABLE samples(trip INTEGER, seq INTEGER, channel INTEGER, connection INTEGER,
            sent INTEGER, received INTEGER, value NUMERIC, outcome INTEGER, raw BLOB,
            PRIMARY KEY(trip,seq,channel), FOREIGN KEY(trip,channel) REFERENCES channels(trip,channel) ON DELETE CASCADE) WITHOUT ROWID""")
        execute("""CREATE TABLE events(trip INTEGER REFERENCES trips(trip) ON DELETE CASCADE,
            seq INTEGER, at INTEGER, kind TEXT)""")
        execute("CREATE INDEX trip_events ON events(trip,seq)")
    }

    override fun begin(header: TripHeader) {
        channels.clear()
        sources.clear()
        execute("INSERT INTO trips(id,car,name,started,build,main_ecu,fuel_model) VALUES(?,?,?,?,?,?,?)",
            header.id, header.carId, header.name, header.started, build, header.mainEcu, header.fuelModel?.let { Json.encodeToString(it) })
        trip = number("SELECT last_insert_rowid()")
    }

    override fun identify(header: TripHeader) {
        execute("UPDATE trips SET car=?,name=?,main_ecu=?,fuel_model=? WHERE id=? AND reason IS NULL",
            header.carId, header.name, header.mainEcu, header.fuelModel?.let { Json.encodeToString(it) }, header.id)
    }

    private fun channel(item: TripChannel, batch: SampleBatch): Long {
        val field = item.field
        val index = channels.getOrPut(item) {
            val number = channels.size + 1L
            val type = when {
                field.flags.isNotEmpty() -> "flags"
                field.states.isNotEmpty() -> "code"
                else -> "number"
            }
            execute("INSERT INTO channels VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                trip, number, item.ecu, item.protocol, item.request, field.id, field.name, field.unit,
                type, item.source, if (item.confirmed) 1 else 0, item.fileId, item.version, definition(item))
            number
        }
        val old = sources.put(item.ecu to field.id, index)
        if (old != null && old != index)
            execute("INSERT INTO events VALUES(?,?,?,?)", trip, batch.sequence, batch.receivedMs, "Source $old to $index")
        return index
    }

    override fun append(batches: List<SampleBatch>) = transaction {
        var count = 0
        for (batch in batches) {
            if (batch.event != null)
                execute("INSERT INTO events VALUES(?,?,?,?)", trip, batch.sequence, batch.receivedMs, batch.event)
            for (sample in batch.samples) {
                val value = when (val v = sample.value) {
                    is MeasuredValue.Number -> v.value
                    is MeasuredValue.Code -> v.code
                    is MeasuredValue.Flags -> v.mask
                    MeasuredValue.NotAvailable, null -> null
                }
                if (value != null) count++
                val known = sample.resumed && (sample.channel.ecu to sample.channel.field.id) in sources
                val index = channel(sample.channel, batch)
                if (known)
                    execute("INSERT INTO resumptions VALUES(?,?,?)", trip, batch.sequence, index)
                execute("INSERT INTO samples VALUES(?,?,?,?,?,?,?,?,?)", trip, batch.sequence,
                    index, batch.connection, batch.sentMs, batch.receivedMs,
                    value, sample.outcome.code, sample.raw?.map { it.toByte() }?.toByteArray())
            }
        }
        execute("UPDATE trips SET checkpoint=?,elapsed=max(elapsed,?),values_saved=values_saved+? WHERE trip=?",
            batches.last().sequence, batches.maxOf { it.receivedMs }, count, trip)
    }

    override fun finish(end: TripEnd, durationMs: Long, elapsedMs: Long) {
        transaction {
            execute("DELETE FROM trips WHERE trip=? AND values_saved=0", trip)
            execute("""INSERT INTO events SELECT trip,checkpoint+1,?,? FROM trips WHERE trip=? AND reason IS NULL""",
                elapsedMs, end.name, trip)
            execute("UPDATE trips SET duration=?,elapsed=?,reason=? WHERE trip=? AND reason IS NULL", durationMs, elapsedMs, end.name, trip)
        }
    }

    override fun edit(id: String, note: String?): TripSummary? {
        var result: TripSummary? = null
        transaction {
            if (note == null) {
                // Delete the whole primary-key range once, before per-channel cascades.
                execute("DELETE FROM samples WHERE trip=(SELECT trip FROM trips WHERE id=? AND reason IS NOT NULL)", id)
                execute("DELETE FROM trips WHERE id=? AND reason IS NOT NULL", id)
            } else execute("UPDATE trips SET note=? WHERE id=? AND reason IS NOT NULL", note, id)
            check(number("SELECT changes()") == 1L)
            result = latest()
        }
        return result
    }

    override fun summary() = latest(trip)

    private fun latest(expected: Long? = null): TripSummary? =
        db.prepare("""SELECT trip,name,started,duration,reason,
            (SELECT count(*) FROM events WHERE trip=trips.trip AND kind='Gap')
            FROM trips WHERE reason IS NOT NULL ORDER BY trip DESC LIMIT 1""").use { row ->
            if (!row.step()) return@use null
            val id = row.getLong(0)
            if (expected != null && expected != id) return@use null
            val counts = mutableMapOf<String, Long>()
            db.prepare("""SELECT c.ecu,c.name,c.field,count(s.value) FROM channels c
                JOIN samples s USING(trip,channel) WHERE c.trip=? GROUP BY c.ecu,c.name,c.field""").use { result ->
                result.bindLong(1, id)
                while (result.step()) {
                    counts["${result.getText(0)} · ${result.getText(1)} (${result.getText(2)})"] = result.getLong(3)
                }
            }
            TripSummary(row.getText(1), row.getLong(2), row.getLong(3), TripEnd.valueOf(row.getText(4)),
                counts, row.getLong(5).toInt())
        }
}

// Format 1. Keep code labels and missing markers alongside the complete numeric conversion.
internal fun definition(channel: TripChannel): ByteArray {
    val bytes = ByteArrayOutputStream()
    val m = channel.field
    DataOutputStream(bytes).use { out ->
        out.writeInt(1)
        out.writeInt(m.bit)
        out.writeInt(m.width)
        out.writeBoolean(m.littleEndian)
        out.writeBoolean(m.signed)
        out.writeDouble(m.factor)
        out.writeDouble(m.divisor)
        out.writeDouble(m.offset)
        out.writeInt(m.states.size)
        for ((code, label) in m.states) {
            out.writeLong(code)
            out.writeUTF(label)
        }
        out.writeInt(m.flags.size)
        m.flags.forEach(out::writeUTF)
        out.writeInt(m.missing.size)
        m.missing.forEach(out::writeLong)
    }
    return bytes.toByteArray()
}

internal class Labels(private val states: Map<Long, String> = emptyMap(), private val flags: List<String> = emptyList()) {
    // Empty for a plain number and for a code without an agreed meaning. The first flag is the highest bit.
    fun of(value: Long): String = if (flags.isEmpty()) states[value].orEmpty() else
        flags.filterIndexed { i, _ -> value and (1L shl (flags.lastIndex - i)) != 0L }.joinToString("; ").ifEmpty { "None" }
}

// A bad snapshot loses its text only. Never allocate from an unchecked count.
internal fun labels(definition: ByteArray): Labels {
    val input = DataInputStream(definition.inputStream())
    return try {
        if (input.readInt() != 1) return Labels()
        input.readInt()
        val width = input.readInt()
        if (width !in 1..32) return Labels()
        input.readFully(ByteArray(2 + 3 * 8))
        val count = input.readInt()
        if (count !in 0..minOf(65536, input.available() / 10)) return Labels()
        val states = buildMap {
            repeat(count) { put(input.readLong(), input.readUTF()) }
        }
        val bits = input.readInt()
        if (bits != 0 && (count != 0 || bits != width)) return Labels()
        val flags = List(bits) { input.readUTF() }
        val missing = input.readInt()
        if (missing * 8L != input.available().toLong()) return Labels()
        Labels(states, flags)
    } catch (_: IOException) {
        Labels()
    }
}

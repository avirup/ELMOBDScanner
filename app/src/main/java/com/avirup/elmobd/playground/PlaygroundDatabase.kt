package com.avirup.elmobd.playground

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.avirup.elmobd.engine.*
import com.avirup.elmobd.recording.healthy
import com.avirup.elmobd.recording.malformed
import com.avirup.elmobd.recording.number
import com.avirup.elmobd.recording.run
import com.avirup.elmobd.recording.setAside
import com.avirup.elmobd.recording.snapshot
import com.avirup.elmobd.recording.transaction
import java.io.File
import java.io.IOException

// The recordings of the Playground, in a file of their own. Only PlaygroundSession's writer uses this connection, and
// reading opens another one. The bytes of a reply are stored once, whatever they mean.
internal class PlaygroundDatabase(private val file: File, private val build: Int) : PlaygroundStore, AutoCloseable {
    private var db: SQLiteConnection? = null
    private val ready get() = checkNotNull(db) { "The recordings of the Playground are not open" }
    // The open recording, and the short number of each request in it.
    private var recording = 0L
    private val requests = mutableMapOf<Triple<Char, String, String>, Long>()

    override fun freeBytes() = file.parentFile!!.usableSpace
    override fun close() {
        db?.close()
        db = null
    }

    override fun recover() = try {
        prepare(BundledSQLiteDriver().open(file.absolutePath).also { db = it })
    } catch (failure: Exception) {
        close()
        if (malformed(file) || failure.message.orEmpty().contains("malformed", ignoreCase = true)) {
            setAside(file)
            throw IOException("Damaged Playground recordings set aside. Restart the app.")
        }
        throw failure
    }

    private fun prepare(db: SQLiteConnection) {
        val version = db.number("PRAGMA user_version")
        check(version in 0L..2L) { "Playground recordings require a newer app" }
        db.run("PRAGMA foreign_keys=ON")
        db.run("PRAGMA journal_mode=WAL")
        if (version == 0L) db.transaction { create(db) }
        if (version < 2L) db.transaction { addSteps(db) }
        // The check reads everything, so it runs only after an interruption.
        if (db.number("SELECT count(*) FROM recordings WHERE reason IS NULL") > 0) {
            if (!db.healthy()) throw IOException("malformed")
            db.transaction {
                db.run("DELETE FROM recordings WHERE reason IS NULL AND answers=0")
                db.run("UPDATE recordings SET reason=?,duration=elapsed WHERE reason IS NULL", TripEnd.Interrupted.name)
            }
        }
    }

    private fun create(db: SQLiteConnection) {
        db.run("""CREATE TABLE recordings(recording INTEGER PRIMARY KEY, id TEXT UNIQUE, car TEXT, name TEXT, label TEXT,
            started INTEGER, build INTEGER, main_ecu TEXT, private TEXT, elapsed INTEGER DEFAULT 0, duration INTEGER DEFAULT 0,
            answers INTEGER DEFAULT 0, reason TEXT)""")
        db.run("""CREATE TABLE requests(recording INTEGER REFERENCES recordings(recording) ON DELETE CASCADE, request INTEGER,
            protocol TEXT, ecu TEXT, wire TEXT, PRIMARY KEY(recording,request))""")
        db.run("""CREATE TABLE replies(recording INTEGER, seq INTEGER, request INTEGER, connection INTEGER,
            sent INTEGER, received INTEGER, outcome INTEGER, raw BLOB, PRIMARY KEY(recording,seq,request),
            FOREIGN KEY(recording,request) REFERENCES requests(recording,request) ON DELETE CASCADE) WITHOUT ROWID""")
        db.run("""CREATE TABLE events(recording INTEGER REFERENCES recordings(recording) ON DELETE CASCADE,
            seq INTEGER, connection INTEGER, at INTEGER, kind TEXT, PRIMARY KEY(recording,seq)) WITHOUT ROWID""")
        db.run("PRAGMA user_version=1")
    }

    // Version 2. The tests came after the first recordings.
    private fun addSteps(db: SQLiteConnection) {
        db.run("ALTER TABLE recordings ADD COLUMN test TEXT")
        db.run("ALTER TABLE recordings ADD COLUMN plan TEXT")
        db.run("""CREATE TABLE steps(recording INTEGER REFERENCES recordings(recording) ON DELETE CASCADE, number INTEGER, step INTEGER,
            round INTEGER, state TEXT, started INTEGER, confirmed INTEGER, ended INTEGER, typed REAL, PRIMARY KEY(recording,number)) WITHOUT ROWID""")
        db.run("PRAGMA user_version=2")
    }

    override fun begin(header: RecordingHeader) {
        requests.clear()
        with(header) {
            ready.run("INSERT INTO recordings(id,car,name,label,started,build,main_ecu,private,test,plan) VALUES(?,?,?,?,?,?,?,?,?,?)",
                id, carId, name, label, started, build, mainEcu, privateIds.joinToString("\n"), test, order)
        }
        recording = ready.number("SELECT last_insert_rowid()")
    }

    // Kept only when the whole batch was saved, or a failed one would leave numbers without a row.
    override fun append(batches: List<ReplyBatch>) {
        val before = requests.toMap()
        try {
            ready.transaction { write(batches) }
        } catch (failure: Exception) {
            requests.clear()
            requests.putAll(before)
            throw failure
        }
    }

    private fun write(batches: List<ReplyBatch>) {
        var answers = 0
        for (batch in batches) {
            if (batch.event != null) ready.run("INSERT INTO events VALUES(?,?,?,?,?)",
                recording, batch.sequence, batch.connection, batch.receivedMs, batch.event)
            for (step in batch.steps) ready.run("INSERT INTO steps SELECT ?,count(*),?,?,?,?,?,?,? FROM steps WHERE recording=?",
                recording, step.step, step.round, step.state, step.startMs, step.confirmedMs, step.endMs, step.typed, recording)
            for (reply in batch.replies) {
                if (reply.outcome == TripOutcome.Value) answers++
                ready.run("INSERT INTO replies VALUES(?,?,?,?,?,?,?,?)", recording, batch.sequence, request(reply), batch.connection,
                    batch.sentMs, batch.receivedMs, reply.outcome.code, reply.raw?.map { it.toByte() }?.toByteArray())
            }
        }
        ready.run("UPDATE recordings SET elapsed=max(elapsed,?),answers=answers+? WHERE recording=?",
            batches.maxOf { it.receivedMs }, answers, recording)
    }

    private fun request(reply: BlockReply) = requests.getOrPut(Triple(reply.protocol.code, reply.ecu, reply.request.wire)) {
        val number = requests.size + 1L
        ready.run("INSERT INTO requests VALUES(?,?,?,?,?)", recording, number, reply.protocol.code.toString(), reply.ecu, reply.request.wire)
        number
    }

    override fun finish(end: TripEnd, durationMs: Long) = ready.transaction {
        ready.run("DELETE FROM recordings WHERE recording=? AND reason IS NULL AND answers=0", recording)
        ready.run("UPDATE recordings SET duration=?,reason=? WHERE recording=? AND reason IS NULL", durationMs, end.name, recording)
    }

    override fun list(): List<BlockRecording> = snapshot(file) { db ->
        val counts = mutableMapOf<Long, MutableList<RecordedRequest>>()
        db.prepare("""SELECT q.recording,q.ecu,q.wire,sum(r.outcome=0),sum(r.outcome!=0) FROM requests q JOIN replies r USING(recording,request)
            GROUP BY q.recording,q.ecu,q.wire ORDER BY q.ecu,q.wire""").use { row ->
            while (row.step()) counts.getOrPut(row.getLong(0)) { mutableListOf() } +=
                RecordedRequest(row.getText(1), row.getText(2), row.getLong(3).toInt(), row.getLong(4).toInt())
        }
        db.prepare("""SELECT recording,id,car,name,label,started,main_ecu,private,duration,reason,
            (SELECT count(*) FROM events WHERE recording=recordings.recording AND kind='Gap'),test,plan
            FROM recordings WHERE reason IS NOT NULL ORDER BY started DESC,recording DESC""").use { row ->
            buildList {
                while (row.step()) add(BlockRecording(
                    RecordingHeader(row.getText(1), if (row.isNull(2)) null else row.getText(2), row.getText(3), row.getText(4), row.getLong(5),
                        if (row.isNull(6)) null else row.getText(6), row.getText(7).lines().filter { it.isNotEmpty() },
                        if (row.isNull(11)) null else row.getText(11), if (row.isNull(12)) null else row.getText(12)),
                    row.getLong(8), TripEnd.valueOf(row.getText(9)), row.getLong(10).toInt(), counts[row.getLong(0)].orEmpty()))
            }
        }
    }

    override fun read(id: String): List<RecordedReply> = snapshot(file) { db ->
        db.prepare("""SELECT r.seq AS seq,r.connection,r.sent,r.received,q.ecu,q.wire,r.outcome,r.raw,NULL
            FROM recordings c JOIN requests q USING(recording) JOIN replies r USING(recording,request) WHERE c.id=?
            UNION ALL SELECT e.seq,e.connection,e.at,e.at,'','',NULL,NULL,e.kind
            FROM recordings c JOIN events e USING(recording) WHERE c.id=? ORDER BY seq""").use { row ->
            row.bindText(1, id)
            row.bindText(2, id)
            buildList {
                while (row.step()) add(RecordedReply(row.getLong(1).toInt(), row.getLong(2), row.getLong(3), row.getText(4), row.getText(5),
                    if (row.isNull(6)) null else TripOutcome.entries.find { it.code == row.getLong(6).toInt() },
                    if (row.isNull(7)) emptyList() else row.getBlob(7).map { it.toInt() and 0xFF },
                    if (row.isNull(8)) null else row.getText(8)))
            }
        }
    }

    override fun steps(id: String): List<StepRecord> = snapshot(file) { db ->
        db.prepare("""SELECT s.step,s.round,s.state,s.started,s.confirmed,s.ended,s.typed FROM recordings c JOIN steps s USING(recording)
            WHERE c.id=? ORDER BY s.number""").use { row ->
            row.bindText(1, id)
            buildList {
                while (row.step()) add(StepRecord(row.getLong(0).toInt(), row.getLong(1).toInt(), row.getText(2), row.getLong(3), row.getLong(4),
                    row.getLong(5), if (row.isNull(6)) null else row.getDouble(6)))
            }
        }
    }

    // The bytes first and in one go. Deleting them through each request is slow.
    override fun delete(id: String) = ready.transaction {
        ready.run("DELETE FROM replies WHERE recording=(SELECT recording FROM recordings WHERE id=? AND reason IS NOT NULL)", id)
        ready.run("DELETE FROM recordings WHERE id=? AND reason IS NOT NULL", id)
    }
}

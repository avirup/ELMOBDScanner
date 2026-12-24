package com.avirup.elmobdscanner

import android.database.sqlite.SQLiteDatabase

// Keep the original package JSON and catalogue as the authoritative decoder snapshots.
internal fun createResearchTables(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE definition_sources(package TEXT NOT NULL, revision INTEGER NOT NULL,
        target TEXT NOT NULL, request TEXT NOT NULL, field TEXT NOT NULL, bit INTEGER, width INTEGER,
        PRIMARY KEY(package,revision,request,field))""")
    db.execSQL("CREATE INDEX target_request ON definition_sources(target,request)")
    db.execSQL("""CREATE TABLE runs(session TEXT PRIMARY KEY, origin TEXT NOT NULL,
        workload TEXT, configuration TEXT, plan TEXT, confidence TEXT NOT NULL, available INTEGER NOT NULL DEFAULT 0)""")
    db.execSQL("CREATE INDEX pairing_sessions ON sessions(pairing,started)")
    db.execSQL("CREATE INDEX workload_runs ON runs(workload,configuration)")
    db.execSQL("""CREATE TABLE attempts(session TEXT NOT NULL, sequence INTEGER NOT NULL,
        stage TEXT, command TEXT NOT NULL, responder TEXT, observed INTEGER, elapsed INTEGER,
        outcome TEXT NOT NULL, PRIMARY KEY(session,sequence))""")
    db.execSQL("CREATE INDEX request_history ON attempts(command,responder,observed)")
    db.execSQL("""CREATE TABLE investigations(id TEXT PRIMARY KEY, target TEXT NOT NULL,
        request TEXT NOT NULL, hypothesis TEXT, revision TEXT NOT NULL)""")
    db.execSQL("CREATE INDEX candidate_target ON investigations(target,request)")
    db.execSQL("""CREATE TABLE citations(investigation TEXT NOT NULL, session TEXT NOT NULL,
        field TEXT NOT NULL, windowStart INTEGER NOT NULL, windowEnd INTEGER NOT NULL,
        evidence TEXT, CHECK(windowEnd>=windowStart),
        PRIMARY KEY(investigation,session,field,windowStart,windowEnd))""")
    db.execSQL("CREATE INDEX cited_recording ON citations(session)")
    db.execSQL("CREATE INDEX review_scope ON reviews(vehicle,field,id)")
    db.execSQL("ALTER TABLE reviews ADD COLUMN reason TEXT")
    db.execSQL("""CREATE TRIGGER clear_research AFTER DELETE ON sessions BEGIN
        DELETE FROM attempts WHERE session=old.name;
        DELETE FROM citations WHERE session=old.name;
        DELETE FROM runs WHERE session=old.name;
        END""")
    db.execSQL("""CREATE VIEW request_performance AS SELECT s.pairing,r.configuration,r.workload,
        r.plan,r.origin,a.stage,a.command,a.responder,a.outcome,count(*) AS attempts,
        sum(a.elapsed) AS totalMs,max(a.elapsed) AS worstMs,max(a.observed) AS lastSeen
        FROM attempts a JOIN runs r ON r.session=a.session JOIN sessions s ON s.name=r.session
        WHERE r.available=1 AND s.pairing IS NOT NULL AND r.configuration IS NOT NULL
        GROUP BY s.pairing,r.configuration,r.workload,r.plan,r.origin,a.stage,a.command,a.responder,a.outcome""")
}

internal fun SQLiteDatabase.indexSources(pkg: VehicleKnowledge) {
    for (field in pkg.fields) execSQL("INSERT OR IGNORE INTO definition_sources VALUES(?,?,?,?,?,?,?)",
        arrayOf(pkg.id,pkg.version,pkg.target,field.measurement.request,field.key,field.bit,field.width))
}

internal fun SQLiteDatabase.atomic(work: () -> Unit) {
    beginTransaction()
    try {
        work()
        setTransactionSuccessful()
    } finally { endTransaction() }
}

// Each committed package is its own checkpoint. Never join by date or inferred identity.
internal fun SessionStore.reconcileResearch() {
    val db = writableDatabase
    db.execSQL("""INSERT OR IGNORE INTO runs(session,origin,confidence)
        SELECT name,'legacy',CASE WHEN vehicle IS NULL THEN 'provisional' ELSE 'identified' END
        FROM sessions""")
    // Scan only known primary names. Missing sidecars do not invalidate OBD evidence.
    val changes = db.rawQuery("SELECT session,available FROM runs",null).use {
        buildList {
            while (it.moveToNext()) {
                val name = it.getString(0)
                val present = if (java.io.File(directory,name).isFile) 1 else 0
                if (it.getInt(1) != present) add(name to present)
            }
        }
    }
    for (chunk in changes.chunked(128)) db.atomic {
        for ((name,present) in chunk) db.execSQL(
            "UPDATE runs SET available=? WHERE session=?",arrayOf(present,name))
    }
    val pending = db.rawQuery("""SELECT json FROM packages p WHERE NOT EXISTS
        (SELECT 1 FROM definition_sources d WHERE d.package=p.id AND d.revision=p.version)""",null).use {
        buildList { while (it.moveToNext()) add(it.getString(0)) }
    }
    for (json in pending) {
        val pkg = VehicleKnowledge.parse(json)
        db.atomic { db.indexSources(pkg) }
    }
}

internal data class Attempt(val stage: String, val command: String, val responder: String?,
    val observed: Long, val elapsed: Long, val outcome: String)

internal fun SessionStore.appendAttempts(name: String, offset: Long, rows: List<Attempt>) {
    val db = writableDatabase
    db.atomic {
        db.compileStatement("INSERT OR IGNORE INTO attempts VALUES(?,?,?,?,?,?,?,?)").use { statement ->
            rows.forEachIndexed { index, row ->
                statement.bindString(1,name)
                statement.bindLong(2,offset+index)
                statement.bindString(3,row.stage)
                statement.bindString(4,row.command)
                if (row.responder == null) statement.bindNull(5) else statement.bindString(5,row.responder)
                statement.bindLong(6,row.observed)
                statement.bindLong(7,row.elapsed)
                statement.bindString(8,row.outcome)
                statement.executeInsert()
            }
        }
    }
}

// Recent diagnostic responses only. A replacement adapter can reuse vehicle
// support but never inherits timing. Provisional identities have no lookup.
internal fun SessionStore.blockEvidence(pair: Pairing?): Map<String,List<BlockEvidence>> {
    val vehicle = pair?.vehicleId ?: return emptyMap()
    val calibration = pair.calibration ?: return emptyMap()
    return activeBlocks.associateWith { cmd ->
        readableDatabase.rawQuery("""SELECT a.outcome,a.elapsed,s.pairing,
            r.configuration LIKE 'v1|default|false|%' AND a.stage LIKE 'trial-%-block',
            a.session FROM attempts a
            JOIN sessions s ON s.name=a.session JOIN runs r ON r.session=a.session
            WHERE a.command=? AND s.vehicle=? AND s.bus=? AND s.ecu=? AND s.calibration=?
            AND r.origin='diagnostic' AND r.available=1 AND s.ended IS NOT NULL
            AND a.outcome NOT IN ('SKIPPED','INTERRUPTED')
            ORDER BY a.observed DESC,a.sequence DESC LIMIT 12""",
            arrayOf(cmd,vehicle,pair.bus,pair.ecu,calibration)).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val label = rows.getString(0).substringBefore(' ')
                    val kind = Reply.entries.firstOrNull { it.name == label } ?: continue
                    val timed = pair.key != null && rows.getString(2) == pair.key && rows.getInt(3) == 1
                    add(BlockEvidence(kind,if (timed) rows.getLong(1) else null,rows.getString(4)))
                }
            }
        }
    }
}

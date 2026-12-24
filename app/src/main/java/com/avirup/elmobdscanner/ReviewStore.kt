package com.avirup.elmobdscanner

import android.database.sqlite.SQLiteDatabase
import com.avirup.elmobdscanner.vehicles.*
import com.google.gson.Gson
import java.io.File

internal fun createReviewTables(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE assessments(session TEXT, field TEXT, fingerprint TEXT NOT NULL,
        package TEXT, held INTEGER, eligible INTEGER, result TEXT, PRIMARY KEY(session,field))""")
    db.execSQL("CREATE INDEX assessed_field ON assessments(field)")
    db.execSQL("""CREATE TRIGGER clear_assessments AFTER DELETE ON sessions BEGIN
        DELETE FROM assessments WHERE session=old.name; END""")
    db.execSQL("""CREATE TABLE reviews(id INTEGER PRIMARY KEY, vehicle TEXT, field TEXT,
        decision TEXT, recorded INTEGER, evidence TEXT, reason TEXT)""")
}

internal fun SessionStore.rides(directory: File): List<ResearchRide> {
    val indexed = readableDatabase.rawQuery("""SELECT name,vehicle,bus,ecu,calibration,manifest,ended,outcome,vehicle_file
        FROM sessions LEFT JOIN catalogues ON sessions.definitions=catalogues.id""",null).use { c ->
        buildMap {
            while (c.moveToNext()) {
                val name = c.getString(0)
                put(name,ResearchRide(File(directory,name),c.getString(1),c.getString(2),c.getString(3),c.getString(4),
                    c.getString(5).orEmpty(),!c.isNull(6) && !c.getString(7).orEmpty().contains("interrupt",true),c.getString(8)))
            }
        }
    }
    return directory.listFiles().orEmpty().filter { it.isFile && isRecording(it.name) &&
        !it.name.startsWith("Phone-") }.sortedByDescending { it.name.substringAfter('-') }.map {
        indexed[it.name] ?: ResearchRide(it,null,null,null,null,"",false)
    }
}

internal data class Observation(val session: String, val fingerprint: String, val held: Boolean,
    val eligible: Boolean, val result: Assessment)

internal enum class Decision { Approve, Diagnostics, Reject, Suspended }

internal data class FieldReview(val key: String, val field: VehicleField, val observations: List<Observation>,
    val decision: Decision?, val history: List<String>) {
    val independent = observations.distinctBy { it.fingerprint }
    val qualifying = independent.filter { it.eligible && it.result.usable }
    val missing = buildList {
        if (field.confidence !in setOf("B","D")) add("A decoded physical measurement is required")
        if (field.reference==null) add("No standard reading has the same meaning and unit")
        // Open decision. Without an agreed tolerance a close match proves nothing.
        else add("The app has no agreed tolerance and driving conditions for this comparison yet")
        if (independent.none { it.result.decoded>0 }) add("Capture the matching block with raw replies enabled")
        if (qualifying.count { !it.held }<2) add("Need two development rides with at least three aligned pairs each")
        if (qualifying.none { it.held }) add("Reserve a separate validation ride with at least three aligned pairs")
        if (qualifying.none { it.result.changes>0 }) add("Capture changing values")
        if (observations.any { it.result.contradictions>0 }) add("Resolve contradictory readings before approval")
    }
    val approved get() = decision==Decision.Approve && missing.isEmpty()
}

private val reviewJson = Gson()

internal fun SessionStore.review(vehicle: String, file: VehicleFile, field: VehicleField): FieldReview {
    val key=file.key(field)
    val observations=readableDatabase.rawQuery("""SELECT a.session,a.fingerprint,a.held,a.eligible,a.result
        FROM assessments a JOIN sessions s ON s.name=a.session WHERE s.vehicle=? AND a.field=?
        ORDER BY s.started""",arrayOf(vehicle,key)).use { c ->
        buildList {
            while (c.moveToNext()) if (File(directory,c.getString(0)).isFile) add(Observation(c.getString(0),c.getString(1),c.getInt(2)==1,
                c.getInt(3)==1,reviewJson.fromJson(c.getString(4),Assessment::class.java)))
        }
    }
    val decisions=readableDatabase.rawQuery("""SELECT decision,recorded FROM reviews
        WHERE vehicle=? AND field=? ORDER BY id DESC""",arrayOf(vehicle,key)).use { c ->
        buildList {
            while (c.moveToNext()) add(c.getString(0) to java.time.Instant.ofEpochMilli(c.getLong(1)))
        }
    }
    return FieldReview(key,field,observations,decisions.firstOrNull()?.let { Decision.valueOf(it.first) },
        decisions.map { it.first+" · "+it.second })
}

internal fun SessionStore.decide(vehicle: String, file: VehicleFile, field: VehicleField, decision: Decision, reason: String? = null) {
    val current=review(vehicle,file,field)
    require(decision!=Decision.Approve || current.missing.isEmpty()) { "Evidence incomplete" }
    writableDatabase.execSQL("INSERT INTO reviews(vehicle,field,decision,recorded,evidence,reason) VALUES(?,?,?,?,?,?)",
        arrayOf(vehicle,current.key,decision.name,System.currentTimeMillis(),
            current.independent.joinToString(",") { it.fingerprint },reason))
}

internal fun SessionStore.assess(pkg: VehicleFile, selected: List<ResearchRide>, held: String?): String {
    require(selected.isNotEmpty() && selected.all { it.fits(pkg.id,pkg.matches) })
    val processed=selected.map { it to it.replay(pkg) }
    val db=writableDatabase
    db.beginTransaction()
    try {
        for ((ride,report) in processed) {
            if (ride.vehicle==null) continue
            check(db.rawQuery("SELECT 1 FROM sessions WHERE name=?",arrayOf(ride.name)).use { it.moveToFirst() })
            for ((key,assessment) in report.fields) {
                // Freeze the validation split at the first assessment of this interpretation.
                val prior=db.rawQuery("""SELECT held FROM assessments WHERE field=? AND
                    (session=? OR fingerprint=?) LIMIT 1""",arrayOf(key,ride.name,report.fingerprint)).use {
                    if (it.moveToFirst()) it.getInt(0) else null
                }
                val hold=prior ?: if (ride.name==held) 1 else 0
                db.execSQL("INSERT OR REPLACE INTO assessments VALUES(?,?,?,?,?,?,?)",arrayOf(
                    ride.name,key,report.fingerprint,pkg.tag,hold,
                    if (ride.complete && isTrip(ride.name) && report.moving) 1 else 0,
                    reviewJson.toJson(assessment)))
            }
        }
        for (vehicle in selected.mapNotNull { it.vehicle }.distinct()) for (field in pkg.fields) {
            val state=review(vehicle,pkg,field)
            if (state.decision==Decision.Approve && !state.approved) decide(vehicle,pkg,field,Decision.Suspended)
        }
        db.setTransactionSuccessful()
    } finally { db.endTransaction() }
    val fields = processed.flatMap { it.second.fields.values }
    return "Replayed " + processed.size + " recordings · "+fields.sumOf { it.decoded }+
        " decoded · "+fields.sumOf { it.matched }+" paired · "+fields.sumOf { it.failed }+" failed" +
        if (selected.first().vehicle==null) "\nUnverified vehicle · results are available in the ZIP preview only." else ""
}

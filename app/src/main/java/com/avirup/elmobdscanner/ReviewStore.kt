package com.avirup.elmobdscanner

import android.database.sqlite.SQLiteDatabase
import com.google.gson.Gson
import java.io.File

internal fun createReviewTables(db: SQLiteDatabase) {
    db.execSQL("ALTER TABLE sessions ADD COLUMN bus TEXT")
    db.execSQL("""CREATE TABLE assessments(session TEXT, field TEXT, fingerprint TEXT NOT NULL,
        package TEXT, held INTEGER, eligible INTEGER, result TEXT, PRIMARY KEY(session,field))""")
    db.execSQL("CREATE INDEX assessed_field ON assessments(field)")
    db.execSQL("""CREATE TRIGGER clear_assessments AFTER DELETE ON sessions BEGIN
        DELETE FROM assessments WHERE session=old.name; END""")
    db.execSQL("""CREATE TABLE reviews(id INTEGER PRIMARY KEY, vehicle TEXT, field TEXT,
        decision TEXT, recorded INTEGER, evidence TEXT)""")
}

internal fun SessionStore.rides(directory: File): List<ResearchRide> {
    val indexed = readableDatabase.rawQuery("""SELECT name,vehicle,bus,ecu,calibration,manifest,ended,outcome
        FROM sessions LEFT JOIN catalogues ON sessions.definitions=catalogues.id ORDER BY started DESC""",null).use { c ->
        buildMap {
            while (c.moveToNext()) {
                val name = c.getString(0)
                val ecu=c.getString(3)
                val cal=c.getString(4)
                // Older Eon sessions pinned the calibration-specific catalogue only on CAN 6.
                val manifest=c.getString(5).orEmpty()
                val bus=c.getString(2) ?: if (ecu=="7E8" && cal==Definitions.EON_CAL &&
                    "hyundai.eon@" in manifest && isTrip(name)) "6" else null
                put(name,ResearchRide(File(directory,name),c.getString(1),bus,ecu,cal,manifest,
                    !c.isNull(6) && !c.getString(7).orEmpty().contains("interrupt",true)))
            }
        }
    }
    return directory.listFiles().orEmpty().filter { it.isFile && isRecording(it.name) &&
        !it.name.startsWith("Phone-") }.sortedByDescending { it.name.substringAfter('-') }.map {
        (indexed[it.name] ?: ResearchRide(it,null,null,null,null,"",false)).identifyLegacy()
    }
}

internal data class Observation(val session: String, val fingerprint: String, val held: Boolean,
    val eligible: Boolean, val result: Assessment)

internal enum class Decision { Approve, Diagnostics, Reject, Suspended }

internal data class FieldReview(val field: KnowledgeField, val observations: List<Observation>,
    val decision: Decision?, val history: List<String>) {
    val independent = observations.distinctBy { it.fingerprint }
    val qualifying = independent.filter { it.eligible && it.result.usable &&
        it.result.conditions.any { label -> label in field.reference?.conditions.orEmpty() } }
    val missing = buildList {
        val rule = field.reference
        if (field.declared !in setOf(Confidence.Experimental,Confidence.VerifiedProprietary))
            add("A decoded physical measurement is required")
        if (rule==null) add("Define an independent PID, matching units, tolerance and operating conditions")
        if (independent.none { it.result.decoded>0 }) add("Capture the matching block with raw replies enabled")
        if (qualifying.count { !it.held }<2) add("Need two development rides with at least three aligned pairs each")
        if (qualifying.none { it.held }) add("Reserve a separate validation ride with at least three aligned pairs and a required condition")
        if (qualifying.none { it.result.changes>0 }) add("Capture changing values")
        if (observations.any { it.result.contradictions>0 }) add("Resolve contradictory readings before approval")
        val absent = rule?.conditions.orEmpty() - qualifying.flatMap { it.result.conditions }.toSet()
        if (absent.isNotEmpty()) add("Missing conditions · " + absent.joinToString())
    }
    val approved get() = decision==Decision.Approve && missing.isEmpty()
}

private val reviewJson = Gson()

internal fun SessionStore.review(vehicle: String, field: KnowledgeField): FieldReview {
    val observations=readableDatabase.rawQuery("""SELECT a.session,a.fingerprint,a.held,a.eligible,a.result
        FROM assessments a JOIN sessions s ON s.name=a.session WHERE s.vehicle=? AND a.field=?
        ORDER BY s.started""",arrayOf(vehicle,field.key)).use { c ->
        buildList {
            while (c.moveToNext()) if (File(directory,c.getString(0)).isFile) add(Observation(c.getString(0),c.getString(1),c.getInt(2)==1,
                c.getInt(3)==1,reviewJson.fromJson(c.getString(4),Assessment::class.java)))
        }
    }
    val decisions=readableDatabase.rawQuery("""SELECT decision,recorded FROM reviews
        WHERE vehicle=? AND field=? ORDER BY id DESC""",arrayOf(vehicle,field.key)).use { c ->
        buildList {
            while (c.moveToNext()) add(c.getString(0) to java.time.Instant.ofEpochMilli(c.getLong(1)))
        }
    }
    return FieldReview(field,observations,decisions.firstOrNull()?.let { Decision.valueOf(it.first) },
        decisions.map { it.first+" · "+it.second })
}

internal fun SessionStore.decide(vehicle: String, field: KnowledgeField, decision: Decision, reason: String? = null) {
    val current=review(vehicle,field)
    require(decision!=Decision.Approve || current.missing.isEmpty()) { "Evidence incomplete" }
    writableDatabase.execSQL("INSERT INTO reviews(vehicle,field,decision,recorded,evidence,reason) VALUES(?,?,?,?,?,?)",
        arrayOf(vehicle,field.key,decision.name,System.currentTimeMillis(),
            current.independent.joinToString(",") { it.fingerprint },reason))
}

internal fun SessionStore.assess(pkg: VehicleKnowledge, selected: List<ResearchRide>, held: String?): String {
    require(selected.isNotEmpty() && selected.all { it.matches(pkg) })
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
            val state=review(vehicle,field)
            if (state.decision==Decision.Approve && !state.approved) decide(vehicle,field,Decision.Suspended)
        }
        db.setTransactionSuccessful()
    } finally { db.endTransaction() }
    val fields = processed.flatMap { it.second.fields.values }
    return "Replayed " + processed.size + " recordings · "+fields.sumOf { it.decoded }+
        " decoded · "+fields.sumOf { it.matched }+" paired · "+fields.sumOf { it.failed }+" failed" +
        if (selected.first().vehicle==null) "\nUnverified vehicle · results are available in the ZIP preview only." else ""
}

// This path only fills a compatible standard display channel. It never feeds
// the fuel integrator, guard, raw logger or the independent reference stream.
internal class ApprovedSources(fields: List<KnowledgeField>) {
    private val allowed=fields.associateBy { it.key }.toMutableMap()
    private val refs=mutableMapOf<String,Pair<Long,Double>>()
    fun gap() = refs.clear()
    fun observe(tx: Transaction) {
        val value=tx.samples.firstOrNull()?.takeIf { it.quality=="valid" }?.value?.toDoubleOrNull()
        if (value==null) refs.remove(tx.command) else refs[tx.command]=tx.endMs to value
    }
    fun alternatives(tx: Transaction, suspendField: (KnowledgeField)->Unit): List<Pair<Transaction,Long>> = buildList {
        for (sample in tx.samples) {
            val field=allowed[sample.signal] ?: continue
            val rule=field.reference ?: continue
            val standard=measurements.getValue(rule.pid)
            val value=sample.value.toDoubleOrNull()
            val recent=refs[rule.pid]?.takeIf { tx.endMs-it.first in 0..rule.skewMs.toLong() }
            if (sample.quality in setOf("layout-mismatch","out-of-range") ||
                value!=null && (value !in requireNotNull(standard.expectedRange) ||
                    recent!=null && kotlin.math.abs(value-recent.second)>rule.tolerance)) {
                allowed.remove(field.key)
                suspendField(field)
                continue
            }
            if (sample.quality!="experimental" || value==null) continue
            val row=Reading(standard.label,"Approved "+field.key,number(value),standard.unit)
            add(tx.copy(command=rule.pid,raw="",samples=listOf(row)) to field.measurement.intervalMs.toLong())
        }
    }
}

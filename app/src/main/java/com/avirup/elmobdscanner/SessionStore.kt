package com.avirup.elmobdscanner

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

// The immutable primary CSV name is the session key. All sidecars share its stem.
// Files remain independently recoverable even if the secondary index is lost.
internal class SessionStore(context: Context) : SQLiteOpenHelper(context, "sessions.db", null, 4) {
    val directory = java.io.File(context.filesDir,"sessions")
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE catalogues(id INTEGER PRIMARY KEY, manifest TEXT NOT NULL UNIQUE)")
        db.execSQL("""CREATE TABLE sessions(
            name TEXT PRIMARY KEY, started TEXT NOT NULL, ended TEXT, outcome TEXT,
            vehicle TEXT, adapter TEXT, ecu TEXT, calibration TEXT, pairing TEXT,
            options TEXT, definitions INTEGER REFERENCES catalogues(id), fuel TEXT, calibration_state TEXT,
            baseline TEXT, followup TEXT, gaps INTEGER, air_seconds REAL, injector_seconds REAL)""")
        createKnowledgeTables(db)
        createReviewTables(db)
        createResearchTables(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createKnowledgeTables(db)
        if (oldVersion < 3) createReviewTables(db)
        if (oldVersion < 4) createResearchTables(db)
    }

    fun begin(name: String, start: Instant, pair: Pairing?, options: String,
              packages: List<DefinitionPackage>, config: FuelConfig?, origin: String,
              workload: String, configuration: String, plan: String) = writableDatabase.atomic {
        val versions = packages.joinToString(";") { pkg ->
            pkg.id + "@" + pkg.version + "=" + pkg.definitions.joinToString(",") {
                it.request + "/" + it.id + "@" + it.version
            }
        }
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO catalogues(manifest) VALUES(?)",arrayOf(versions))
        val catalogue = db.rawQuery("SELECT id FROM catalogues WHERE manifest=?",arrayOf(versions)).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
        db.insertOrThrow("sessions", null, ContentValues().apply {
            put("name",name)
            put("started",start.toString())
            put("vehicle",pair?.vehicleId)
            put("bus",pair?.bus)
            put("adapter",pair?.adapterId)
            put("ecu",pair?.ecu)
            put("calibration",pair?.calibration)
            put("pairing",pair?.key)
            put("options",options)
            put("definitions",catalogue)
            put("fuel",config?.encode())
            put("calibration_state",config?.status)
        })
        db.execSQL("INSERT INTO runs VALUES(?,?,?,?,?,?,1)",arrayOf(name,origin,workload,configuration,
            plan,if (pair?.vehicleId == null) "provisional" else "identified"))
    }

    fun finish(name: String, end: Instant, outcome: String, gaps: Int, fuel: FuelEngine?) {
        writableDatabase.update("sessions",ContentValues().apply {
            put("ended",end.toString())
            put("outcome",outcome)
            put("gaps",gaps)
            put("air_seconds",fuel?.density?.seconds)
            put("injector_seconds",fuel?.injection?.seconds)
        },"name=?",arrayOf(name))
    }

    fun link(cycle: DiagnosticCycle) {
        writableDatabase.update("sessions",ContentValues().apply {
            put("baseline",cycle.before)
            put("followup",cycle.after.ifBlank { null })
        },"name=?",arrayOf(cycle.drive))
    }

    // Only rows from the previous process may be marked interrupted. A file's
    // last write is a lower bound, not the actual time at which capture stopped.
    fun recover() {
        writableDatabase.execSQL("UPDATE sessions SET outcome='Interrupted' WHERE ended IS NULL AND outcome IS NULL")
    }

    fun remove(name: String) {
        writableDatabase.delete("sessions","name=?",arrayOf(name))
    }

    // Diagnostic drives share the trip file name. Only the recorded origin tells them apart.
    fun diagnosticNames(): Set<String> = readableDatabase.rawQuery(
        "SELECT session FROM runs WHERE origin IN ('diagnostic','optimizer')",null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    fun describe(name: String): String? = readableDatabase.query("sessions",
        arrayOf("started","ended","vehicle","adapter","ecu","options","calibration_state","outcome"),
        "name=?",arrayOf(name),null,null,null).use { c ->
        if (!c.moveToFirst()) return@use null
        buildString {
            appendLine(c.getString(0) + " – " + (c.getString(1) ?: "End unknown"))
            if (c.getString(7) == "Interrupted") appendLine("Interrupted session")
            if (c.getString(5).startsWith("Vehicle")) {
                appendLine("Vehicle " + (c.getString(2)?.take(10) ?: "unknown") +
                    " · Adapter " + (c.getString(3)?.take(10) ?: "unknown") +
                    " · ECU " + (c.getString(4) ?: "unknown"))
            }
            append(c.getString(5))
            c.getString(6)?.let { append("\n$it") }
        }
    }
}

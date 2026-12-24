package com.avirup.elmobdscanner

import android.database.sqlite.SQLiteDatabase

internal fun createKnowledgeTables(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE packages(id TEXT, version INTEGER, target TEXT NOT NULL,
        json TEXT NOT NULL, active INTEGER NOT NULL, PRIMARY KEY(id,version))""")
    db.execSQL("CREATE UNIQUE INDEX current_package ON packages(target) WHERE active=1")
    db.execSQL("""CREATE TABLE field_stats(session TEXT, field TEXT, good INTEGER, failed INTEGER,
        low REAL, high REAL, last TEXT, PRIMARY KEY(session,field),
        FOREIGN KEY(session) REFERENCES sessions(name) ON DELETE CASCADE)""")
    db.execSQL("""CREATE TRIGGER remove_stats AFTER DELETE ON sessions BEGIN
        DELETE FROM field_stats WHERE session=old.name; END""")
}

internal data class Installed(val pkg: VehicleKnowledge, val active: Boolean)

internal fun SessionStore.installed() = readableDatabase.rawQuery(
    "SELECT json,active FROM packages ORDER BY id,version DESC",null).use { cursor ->
    buildList {
        while (cursor.moveToNext()) add(Installed(VehicleKnowledge.parse(cursor.getString(0)),cursor.getInt(1)==1))
    }
}

internal fun SessionStore.resolveKnowledge(pair: Pairing): VehicleKnowledge? {
    val cal = pair.calibration ?: return null
    val base = listOf(pair.bus,pair.ecu,cal,"").joinToString("|")
    return readableDatabase.rawQuery(
        "SELECT json FROM packages WHERE active=1 AND target IN (?,?) ORDER BY length(target) DESC LIMIT 1",
        arrayOf(base,base+pair.vehicleId.orEmpty())).use {
        if (it.moveToFirst()) VehicleKnowledge.parse(it.getString(0)).takeIf { pkg -> pkg.matches(pair) } else null
    }
}

internal fun VehicleKnowledge.checkUpdate(history: List<Installed>) {
    val known = history.map { it.pkg }.filter { it.id == id }
    require(known.all { it.target == target }) { "Use a new package ID for a different ECU target" }
    require(known.all { it.version < version }) { "Package version already stored or superseded" }
    val prior = known.flatMap { it.fields }.groupBy { it.measurement.id }
    for (field in fields) {
        val versions = prior[field.measurement.id] ?: continue
        require(versions.all { it.copy(measurement=it.measurement.copy(label=field.measurement.label,
            displayName=field.measurement.displayName)) == field || it.measurement.version < field.measurement.version }) {
            "Increase the field version for " + field.measurement.label
        }
    }
}

// Archived JSON is immutable. Switching the active pointer also supports rollback.
internal fun SessionStore.selectPackage(pkg: VehicleKnowledge, install: Boolean, enable: Boolean) {
    val db = writableDatabase
    db.beginTransaction()
    try {
        if (install) {
            pkg.checkUpdate(installed())
            db.execSQL("INSERT INTO packages VALUES(?,?,?,?,0)",arrayOf(pkg.id,pkg.version,pkg.target,pkg.json))
            db.indexSources(pkg)
        }
        if (enable) db.execSQL("UPDATE packages SET active=0 WHERE target=?",arrayOf(pkg.target))
        db.compileStatement("UPDATE packages SET active=? WHERE id=? AND version=? AND target=?").use {
            it.bindLong(1,if (enable) 1L else 0L)
            it.bindString(2,pkg.id)
            it.bindLong(3,pkg.version.toLong())
            it.bindString(4,pkg.target)
            check(it.executeUpdateDelete()==1)
        }
        db.setTransactionSuccessful()
    } finally { db.endTransaction() }
}

internal class FieldStats {
    var good = 0
    var failed = 0
    var low: Double? = null
    var high: Double? = null
    var last = ""
    fun accept(r: Reading) {
        if (r.quality !in listOf("experimental","unscaled")) {
            failed++
            return
        }
        good++
        last = r.value
        r.value.toDoubleOrNull()?.let {
            low = minOf(low ?: it,it)
            high = maxOf(high ?: it,it)
        }
    }
}

internal fun SessionStore.saveStats(name: String, stats: Map<String,FieldStats>) {
    val db = writableDatabase
    db.beginTransaction()
    try {
        for ((field,s) in stats) db.execSQL("INSERT OR REPLACE INTO field_stats VALUES(?,?,?,?,?,?,?)",
            arrayOf(name,field,s.good,s.failed,s.low,s.high,s.last))
        db.setTransactionSuccessful()
    } finally { db.endTransaction() }
}

internal fun SessionStore.fieldHistory(vehicleId: String): Map<String,String> = readableDatabase.rawQuery(
    """SELECT field,count(*),sum(good),sum(failed),min(low),max(high)
       FROM field_stats JOIN sessions ON sessions.name=field_stats.session
       LEFT JOIN runs ON runs.session=sessions.name
       WHERE sessions.vehicle=? AND coalesce(runs.available,1)=1 GROUP BY field""",arrayOf(vehicleId)).use {
    buildMap {
        while (it.moveToNext()) {
            val range = if (it.isNull(4)) "" else " · " + it.getString(4) + "–" + it.getString(5)
            put(it.getString(0),it.getInt(1).toString()+" recordings · "+it.getInt(2)+" decoded · "+
                it.getInt(3)+" rejected"+range)
        }
    }
}

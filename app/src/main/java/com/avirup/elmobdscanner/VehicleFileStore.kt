package com.avirup.elmobdscanner

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.avirup.elmobdscanner.vehicles.CatalogueEntry
import com.avirup.elmobdscanner.vehicles.VehicleFacts
import com.avirup.elmobdscanner.vehicles.VehicleFile
import com.avirup.elmobdscanner.vehicles.VEHICLE_FILE_LIMIT
import com.avirup.elmobdscanner.vehicles.checkUpdate
import com.avirup.elmobdscanner.vehicles.entry
import com.avirup.elmobdscanner.vehicles.parseVehicleFile
import com.avirup.elmobdscanner.vehicles.readIndex
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal val Pairing.facts get() = VehicleFacts(bus,ecu,calibration)

// One vehicle in the list. Versions are newest first and include the one that came with the app.
internal class ListedVehicle(val current: CatalogueEntry, val bundled: CatalogueEntry?, val versions: List<CatalogueEntry>) {
    val imported get() = current !== bundled
}

internal class VehicleList(val vehicles: List<ListedVehicle>, val unreadable: Int)

internal fun readLimited(input: InputStream, limit: Int): ByteArray {
    val content = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return content.toByteArray()
        require(content.size() + count <= limit) { "The file is larger than ${limit / 1024} KiB" }
        content.write(buffer,0,count)
    }
}

// Imported files, and what each car has answered to them. Files that come with the app stay in
// its assets. This database is separate from recordings, so a problem here cannot affect them. Nothing here reaches the scanner.
internal class VehicleFileStore(context: Context) : SQLiteOpenHelper(context,"vehicle-files.db",null,2) {
    private val assets = context.assets
    private val bundled by lazy {
        assets.open("vehicles/index.json").use { readIndex(it.readBytes().decodeToString()) }
    }

    // "replaces" is the version that came with the app when this file was chosen.
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE files(id TEXT NOT NULL, version INTEGER NOT NULL, json TEXT NOT NULL,
            active INTEGER NOT NULL, replaces INTEGER, PRIMARY KEY(id,version))""")
        db.execSQL("CREATE UNIQUE INDEX active_file ON files(id) WHERE active=1")
        createTestTables(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createTestTables(db)
    }

    // "scope" is VehicleMatch.scopeKey, so nothing here carries over to another car or scanner.
    // An empty request in "passed" is the parked check of a file whose match the driver confirmed.
    private fun createTestTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE chosen(scope TEXT PRIMARY KEY, id TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE passed(scope TEXT NOT NULL, file TEXT NOT NULL, request TEXT NOT NULL,
            PRIMARY KEY(scope,file,request))""")
        db.execSQL("""CREATE TABLE replies(scope TEXT NOT NULL, session TEXT NOT NULL, send TEXT NOT NULL, read TEXT NOT NULL,
            at INTEGER NOT NULL, outcome TEXT NOT NULL, ms INTEGER NOT NULL, payload TEXT,
            PRIMARY KEY(session,send,read))""")
        db.execSQL("CREATE INDEX replies_scope ON replies(scope,at)")
    }

    fun choose(scope: String, id: String) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO chosen VALUES(?,?)",arrayOf(scope,id))
    }
    fun chosen(scope: String): String? = readableDatabase.rawQuery("SELECT id FROM chosen WHERE scope=?",arrayOf(scope))
        .use { if (it.moveToFirst()) it.getString(0) else null }

    // The exact file contents. A new version of a file starts again with its parked check.
    private val VehicleFile.digest get() = digest(json)
    fun passed(scope: String, file: VehicleFile): Set<String> = readableDatabase.rawQuery(
        "SELECT request FROM passed WHERE scope=? AND file=?",arrayOf(scope,file.digest)).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun checked(scope: String, file: VehicleFile) = "" in passed(scope,file)

    fun save(scope: String, file: VehicleFile, session: String, at: Long, results: List<BlockResult>,
             passed: List<String>, check: Boolean) = writableDatabase.atomic {
        for (r in results) writableDatabase.execSQL("INSERT OR REPLACE INTO replies VALUES(?,?,?,?,?,?,?,?)",
            arrayOf(scope,session,r.send,r.request.read,at,r.outcome,r.medianMs,r.payload))
        for (id in passed + (if (check) listOf("") else emptyList()))
            writableDatabase.execSQL("INSERT OR IGNORE INTO passed VALUES(?,?,?)",arrayOf(scope,file.digest,id))
    }
    // The newest replies only. Older ones stay in their recordings.
    fun earlier(scope: String): List<EarlierReply> = readableDatabase.rawQuery(
        "SELECT send,read,session,at,outcome,ms,payload FROM replies WHERE scope=? ORDER BY at DESC LIMIT 400",arrayOf(scope)).use { c ->
        buildList { while (c.moveToNext()) add(EarlierReply(c.getString(0),c.getString(1),c.getString(2),c.getLong(3),
            c.getString(4),c.getLong(5),if (c.isNull(6)) null else c.getString(6))) }
    }
    fun forget(sessions: Set<String>) = writableDatabase.atomic {
        for (name in sessions) writableDatabase.execSQL("DELETE FROM replies WHERE session=?",arrayOf(name))
    }

    private class Row(val id: String, val version: Int, val active: Boolean, val replaces: Int?)
    private fun rows(id: String? = null) = readableDatabase.rawQuery("SELECT id,version,active,replaces FROM files" +
        (if (id == null) "" else " WHERE id=?"),id?.let { arrayOf(it) }).use { c ->
        buildList { while (c.moveToNext()) add(Row(c.getString(0),c.getInt(1),c.getInt(2) == 1,if (c.isNull(3)) null else c.getInt(3))) }
    }

    private fun json(id: String, version: Int): String? = readableDatabase.rawQuery(
        "SELECT json FROM files WHERE id=? AND version=?",arrayOf(id,version.toString())).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    fun list(): VehicleList {
        var unreadable = 0
        val saved = rows().mapNotNull { row ->
            runCatching { row to parseVehicleFile(requireNotNull(json(row.id,row.version))).entry("") }
                .getOrElse { unreadable++; null }
        }.groupBy { it.second.id }
        val own = bundled.associateBy { it.id }
        val vehicles = (own.keys + saved.keys).map { id ->
            val mine = saved[id].orEmpty()
            val app = own[id]
            // A newer version in an app update replaces an import, unless it was already passed over.
            val chosen = mine.firstOrNull { (row,_) -> row.active && (app == null || row.version > app.version || row.replaces == app.version) }?.second
            val versions = (mine.map { it.second } + listOfNotNull(app)).sortedByDescending { it.version }
            ListedVehicle(chosen ?: app ?: versions.first(),app,versions)
        }.sortedBy { it.current.name.lowercase() }
        return VehicleList(vehicles,unreadable)
    }

    fun original(entry: CatalogueEntry): String = if (entry.path.isEmpty())
        requireNotNull(json(entry.id,entry.version)) { "This version is no longer saved" }
        else assets.open("vehicles/" + entry.path).use { readLimited(it,VEHICLE_FILE_LIMIT).decodeToString() }

    fun open(entry: CatalogueEntry): VehicleFile = parseVehicleFile(original(entry))

    // An unreadable saved version still blocks reuse of its number.
    private fun known(id: String): List<VehicleFile> {
        val app = bundled.find { it.id == id }?.let(::open)
        return listOfNotNull(app) + rows(id).map { row ->
            runCatching { parseVehicleFile(requireNotNull(json(id,row.version))) }.getOrElse {
                error("Version ${row.version} of this file is saved but cannot be read. Use a new file ID")
            }
        }
    }

    // False means this exact file is already in the list.
    fun check(file: VehicleFile): Boolean = checkUpdate(file,known(file.id))

    fun install(file: VehicleFile) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (check(file)) {
                db.execSQL("INSERT INTO files VALUES(?,?,?,0,NULL)",arrayOf(file.id,file.version,file.json))
                activate(db,file.id,file.version)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun use(entry: CatalogueEntry) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            activate(db,entry.id,entry.version.takeIf { entry.path.isEmpty() })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // A null version goes back to the file that came with the app.
    private fun activate(db: SQLiteDatabase, id: String, version: Int?) {
        db.execSQL("UPDATE files SET active=0 WHERE id=?",arrayOf(id))
        if (version == null) return
        db.compileStatement("UPDATE files SET active=1, replaces=? WHERE id=? AND version=?").use { s ->
            bundled.find { it.id == id }?.let { s.bindLong(1,it.version.toLong()) } ?: s.bindNull(1)
            s.bindString(2,id)
            s.bindLong(3,version.toLong())
            check(s.executeUpdateDelete() == 1) { "This version is no longer saved" }
        }
    }
}

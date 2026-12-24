package com.avirup.elmobdscanner

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class Evidence @JvmOverloads constructor(val outcome: String, val checks: Long, val successes: Long,
                             val elapsed: Long, val misses: Int, val checked: Long, val worstMs: Long = 0) {
    val unsupported get() = misses >= 3
}

// A failed multi-PID request says nothing about the individual PIDs.
internal class Observations(private val ecu: String?, previous: Map<String,Evidence>) {
    private val entries = previous.toMutableMap()
    val changed = mutableSetOf<String>()
    fun snapshot() = entries.toMap()
    private var target = ""
    var record: ((Attempt) -> Unit)? = null
    private val history = ResponseHistory()
    // The usual reply address of an 11-bit CAN module.
    private fun partner(send: String) = send.takeIf { it.length == 3 }?.toIntOrNull(16)?.let { hex(it+8) }
    fun observe(tx: Transaction, stage: String = "", diagnostic: Boolean = false): Reply? {
        val wire = tx.command
        if (wire.startsWith("ATSH") && tx.raw.removeSuffix(">").trim() == "OK") {
            target = wire.drop(4).takeUnless { it == "7DF" || partner(it) == ecu }.orEmpty()
        }
        if (wire != "ATRV" && wire.startsWith("AT")) return null
        val cmd = if (target.isEmpty() || wire == "ATRV") wire else "$target.$wire"
        val quality = tx.samples.firstOrNull()?.quality ?: "unverified"
        if (diagnostic) {
            val expected = if (target.isEmpty()) ecu else partner(target)
            val reply = history.classify(tx,expected)
            record?.invoke(Attempt(stage,cmd,reply.source,tx.utc.toEpochMilli(),
                (tx.endMs-tx.startMs).coerceAtLeast(0),reply.label))
            return reply.kind
        }
        val old = entries[cmd]
        val outcome = when {
            quality == "valid" && (wire.startsWith("21") || wire.startsWith("22")) -> "experimental"
            quality == "valid" && cmd == "ATRV" -> "validated"
            quality == "valid" && tx.samples.map { it.source }.distinct().singleOrNull()?.let { ecu == null || it == ecu } == true -> "validated"
            quality in setOf("experimental","unscaled") -> "experimental"
            quality == "NO DATA" || tx.raw.trimEnd('>',' ','\r','\n') == "NO DATA" -> "no data"
            quality == "Timeout" -> "timeout"
            quality.contains("negative",true) || labMessage(tx.raw.removeSuffix(">"))?.second?.startsWith("7F") == true -> "negative reply"
            else -> "unverified"
        }
        record?.invoke(Attempt(stage,cmd,tx.samples.map { it.source }.distinct().singleOrNull(),
            tx.utc.toEpochMilli(),(tx.endMs-tx.startMs).coerceAtLeast(0),quality.takeIf { it=="Interrupted" } ?: outcome))
        if (quality == "Interrupted" || tx.samples.isEmpty()) return null
        val success = outcome == "validated" || outcome == "experimental"
        entries[cmd] = Evidence(outcome,(old?.checks ?: 0L)+1,(old?.successes ?: 0L)+if(success) 1 else 0,
            (old?.elapsed ?: 0L) + (tx.endMs-tx.startMs).coerceAtLeast(0),
            if (outcome=="no data") (old?.misses ?: 0)+1 else 0,tx.utc.toEpochMilli(),
            maxOf(old?.worstMs ?: 0L,tx.endMs-tx.startMs))
        changed.add(cmd)
        // A valid ordered group verifies its members. Its latency belongs to
        // the whole request, so keep the group as the only timing observation.
        if (outcome == "validated" && cmd.startsWith("01") && cmd.length > 4) {
            for (id in members(cmd)) {
                val prior = entries[id] ?: continue
                if (prior.misses > 0) {
                    entries[id] = prior.copy(misses=0)
                    changed.add(id)
                }
            }
        }
        return null
    }
}

// Only hashed identifiers and capability metadata. Raw frames stay in the session files.
// Plans are written only by the parked optimizer and runtime fallback.
internal class CapabilityStore(context: Context) : SQLiteOpenHelper(context,"readings.db",null,1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE plans(pair TEXT PRIMARY KEY, settings TEXT, updated INTEGER)")
        db.execSQL("CREATE TABLE vehicle(id TEXT PRIMARY KEY, seen INTEGER)")
        db.execSQL("CREATE TABLE adapter(id TEXT PRIMARY KEY, firmware TEXT, seen INTEGER)")
        db.execSQL("CREATE TABLE ecu(id TEXT PRIMARY KEY, vehicle TEXT, address TEXT, bus TEXT, calibration TEXT, packageId TEXT, advertised TEXT, seen INTEGER)")
        db.execSQL("CREATE TABLE pairing(id TEXT PRIMARY KEY, ecu TEXT, adapter TEXT, firmware TEXT, seen INTEGER)")
        db.execSQL("""CREATE TABLE evidence(pair TEXT, command TEXT, outcome TEXT,
            checks INTEGER, successes INTEGER, elapsed INTEGER, misses INTEGER, checked INTEGER,
            worstMs INTEGER, PRIMARY KEY(pair,command))""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun loadPlan(key: String): String? = readableDatabase.rawQuery("SELECT settings FROM plans WHERE pair=?",arrayOf(key))
        .use { if (it.moveToFirst()) it.getString(0) else null }

    fun savePlan(key: String, plan: Tune?) {
        writableDatabase.execSQL("REPLACE INTO plans VALUES(?,?,?)",arrayOf(key,plan?.encode(),System.currentTimeMillis()))
    }

    private fun <T> transaction(work: (SQLiteDatabase)->T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { return work(db).also { db.setTransactionSuccessful() } }
        finally { db.endTransaction() }
    }

    fun connect(p: Pairing, ids: Set<String>): Map<String,Evidence> = transaction { db ->
        val now = System.currentTimeMillis()
        p.adapterId?.let { db.execSQL("REPLACE INTO adapter VALUES(?,?,?)", arrayOf(it,p.firmware,now)) }
        val vehicle = p.vehicleId ?: return@transaction emptyMap()
        db.execSQL("REPLACE INTO vehicle VALUES(?,?)", arrayOf(vehicle,now))
        val ecu = listOf(vehicle,p.bus,p.ecu,p.calibration).joinToString("|")
        db.execSQL("REPLACE INTO ecu VALUES(?,?,?,?,?,?,?,?)",
            arrayOf(ecu,vehicle,p.ecu,p.bus,p.calibration,standardDefinitions.id,ids.sorted().joinToString(","),now))
        val key = p.key ?: return@transaction emptyMap()
        db.execSQL("REPLACE INTO pairing VALUES(?,?,?,?,?)",arrayOf(key,ecu,p.adapterId,p.firmware,now))
        summaries(db,key)
    }

    private fun summaries(db: SQLiteDatabase, key: String): Map<String,Evidence> = buildMap {
        db.rawQuery("SELECT command,outcome,checks,successes,elapsed,misses,checked,worstMs FROM evidence WHERE pair=?",arrayOf(key)).use { c ->
            while (c.moveToNext()) put(c.getString(0),Evidence(c.getString(1),c.getLong(2),
                c.getLong(3),c.getLong(4),c.getInt(5),c.getLong(6),c.getLong(7)))
        }
    }
    fun save(key: String, batch: Observations) = transaction { db ->
        val values = batch.snapshot()
        batch.changed.forEach { cmd ->
            val e = values.getValue(cmd)
            db.execSQL("REPLACE INTO evidence VALUES(?,?,?,?,?,?,?,?,?)",
                arrayOf(key,cmd,e.outcome,e.checks,e.successes,e.elapsed,e.misses,e.checked,e.worstMs))
        }
    }
}

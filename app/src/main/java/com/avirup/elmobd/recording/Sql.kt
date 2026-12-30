package com.avirup.elmobd.recording

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.io.IOException

// Shared by the trips and the recordings of the Playground, which are two files.
internal fun SQLiteConnection.run(sql: String, vararg args: Any?) {
    prepare(sql).use { statement ->
        for ((offset, item) in args.withIndex()) {
            val i = offset + 1
            when (item) {
                null -> statement.bindNull(i)
                is String -> statement.bindText(i, item)
                is ByteArray -> statement.bindBlob(i, item)
                is Double -> statement.bindDouble(i, item)
                is Number -> statement.bindLong(i, item.toLong())
                else -> error("Unsupported field")
            }
        }
        statement.step()
    }
}

internal fun SQLiteConnection.number(sql: String) = prepare(sql).use { check(it.step()); it.getLong(0) }

internal fun SQLiteConnection.transaction(action: () -> Unit) {
    run("BEGIN IMMEDIATE")
    try {
        action()
        run("COMMIT")
    } catch (failure: Exception) {
        runCatching { run("ROLLBACK") }
        throw failure
    }
}

internal fun SQLiteConnection.healthy() = prepare("PRAGMA quick_check").use { it.step() && it.getText(0) == "ok" }

// Its own snapshot, so reading never waits for a recording.
internal fun <T> snapshot(file: File, action: (SQLiteConnection) -> T): T {
    check(file.isFile)
    return BundledSQLiteDriver().open(file.absolutePath).use { db ->
        db.run("PRAGMA query_only=ON")
        db.run("BEGIN")
        action(db)
    }
}

// A malformed SQLite header is distinct from a transient open or I/O failure.
internal fun malformed(file: File) = file.length() in 1L..15L || file.length() >= 16 && file.inputStream().use { input ->
    val bytes = ByteArray(16)
    input.read(bytes) == 16 && bytes.decodeToString() != "SQLite format 3\u0000"
}

// Keeps the damaged file under another name. Close its connection first.
internal fun setAside(file: File) {
    val target = File(file.parentFile, "${file.nameWithoutExtension}-${System.currentTimeMillis()}.damaged")
    if (!file.renameTo(target)) throw IOException("Cannot open recordings. Original kept.")
    for (suffix in listOf("-wal", "-shm", "-journal")) File(file.path + suffix).renameTo(File(target.path + suffix))
}

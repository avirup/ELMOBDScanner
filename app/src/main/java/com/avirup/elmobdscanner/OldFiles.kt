package com.avirup.elmobdscanner

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Recordings and research written before Alpha 30H3. This version has no reader for them. It can only
// put them in one ZIP or delete them, and does neither until the driver asks.
internal class OldFiles(private val context: Context) {
    private val history = context.getSharedPreferences("discovery",Context.MODE_PRIVATE)
    private val labels = context.getSharedPreferences("recording-labels",Context.MODE_PRIVATE)
    private val recordings = File(context.filesDir,"sessions")
    private val folders = listOf(File(context.filesDir,"diagnostic-reports"),recordings)
    private val databases = listOf("sessions.db","capabilities.db").map(context::getDatabasePath)
    private fun databaseFiles() = databases.flatMap { db -> listOf("","-wal","-shm","-journal").map { File(db.path + it) } }.filter { it.isFile }
    private fun files(folder: File) = folder.walkTopDown().filter { it.isFile }.toList()

    fun holds(name: String) = File(recordings,name).isFile

    // Null when there is nothing old on this phone.
    fun size(): Long? = (folders.flatMap(::files) + databaseFiles()).takeIf { it.isNotEmpty() }?.sumOf { it.length() }

    fun names() = files(recordings).map { it.name }.toSet()

    // Names, notes and results live in the app settings, so the ZIP gets them as text.
    private fun notes(): String = buildString {
        for (name in names().sorted()) {
            val lines = listOf("Name" to labels.getString("title:$name",null),"Result" to history.getString("result:$name",null),
                "Notes" to labels.getString("notes:$name",null)).filter { !it.second.isNullOrBlank() }
            if (lines.isEmpty()) continue
            appendLine(name)
            for ((title,text) in lines) appendLine("$title: $text")
            appendLine()
        }
    }

    fun save(output: OutputStream) = ZipOutputStream(output.buffered()).use { zip ->
        fun entry(path: String, write: () -> Unit) {
            zip.putNextEntry(ZipEntry(path))
            write()
            zip.closeEntry()
        }
        for (folder in folders) for (file in files(folder))
            entry(folder.name + "/" + file.relativeTo(folder).invariantSeparatorsPath) { file.inputStream().use { it.copyTo(zip) } }
        for (file in databaseFiles()) entry("databases/" + file.name) { file.inputStream().use { it.copyTo(zip) } }
        entry("notes.txt") { zip.write(notes().toByteArray()) }
    }

    // The recordings go last, so an interrupted deletion is offered again.
    fun delete(gone: Set<String>) {
        val edit = history.edit()
        for (name in gone) edit.remove("result:$name")
        for ((key,value) in history.all) if (key.startsWith("cycle-") && gone.any { it in value.toString() }) edit.remove(key)
        edit.commit()
        labels.edit().apply { for (name in gone) remove("title:$name").remove("notes:$name") }.commit()
        for (db in databases) if (databaseFiles().any { it.path.startsWith(db.path) }) context.deleteDatabase(db.name)
        for (folder in folders) folder.deleteRecursively()
        if (size() != null) throw IOException()
    }
}

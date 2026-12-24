package com.avirup.elmobdscanner

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

internal const val RECORDINGS = "recordings"
internal const val REPORTS = "reports"

// Active writers share these paths and the index. Publish their file list only after close.
internal class RecordingRepository(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    val sessionStore = SessionStore(context)
    val reports = File(context.filesDir, REPORTS)
    val logs = File(context.filesDir, RECORDINGS)
    var sessions by mutableStateOf(listFiles())
        private set
    var exportStatus by mutableStateOf("")
        private set
    var scanExportStatus by mutableStateOf("")
        private set
    var managingFiles by mutableStateOf(false)
        private set

    private val recoveryIndex = CompletableFuture.runAsync { sessionStore.recover() }

    init {
        recoveryIndex.thenRunAsync { sessionStore.reconcileResearch() }.exceptionally {
            main.post { exportStatus = "Research index incomplete · restart to retry" }
            null
        }
    }

    // From before Alpha 30H3. Null once the driver has deleted them, and on a new installation.
    private val old = OldFiles(context)
    var oldFiles by mutableStateOf(old.size())
        private set
    var oldStatus by mutableStateOf("")
        private set

    private fun handleOld(start: String, done: String, failed: String, finished: () -> Unit = {}, work: () -> Unit) {
        if (managingFiles) return
        managingFiles = true
        oldStatus = start
        thread(name = "Old-files") {
            val result = runCatching(work)
            val left = old.size()
            main.post {
                managingFiles = false
                oldFiles = left
                oldStatus = if (result.isSuccess) done else failed
                finished()
            }
        }
    }
    fun saveOld(destination: Uri) = handleOld("Saving…","Saved as one ZIP. The old files are still on this phone.",
        "The ZIP is incomplete. Try again or choose another location.") {
        val output = context.contentResolver.openOutputStream(destination) ?: throw IOException()
        output.use(old::save)
    }
    fun deleteOld(finished: (Set<String>) -> Unit) {
        val gone = old.names() - sessions.toSet()
        handleOld("Deleting…","","Some old files could not be deleted. Try again.",{ finished(gone) }) { old.delete(gone) }
    }

    fun awaitIndexRecovery() { recoveryIndex.join() }

    fun listFiles() = logs.list()?.sortedDescending().orEmpty()

    fun publishFiles(files: List<String>) {
        sessions = files
    }

    fun repair(name: String) = recoverRecording(logs, reports, name)

    fun recoverInterrupted(report: (String) -> Unit) {
        // An old recording that was interrupted stays as it is.
        history.getString("openLog", null)?.takeIf(old::holds)?.let { history.edit().remove("openLog").commit() }
        history.getString("openLog", null)?.let { name ->
            managingFiles = true
            report("Checking interrupted recording…")
            val present = name in sessions
            // Hide the interrupted session until all its files have been checked.
            sessions = sessions.filterNot { it == name }
            thread(name = "Trip-recovery") {
                val repaired = runCatching { repair(name) }
                val result = when {
                    repaired.isFailure -> "Partial recording · recovery failed"
                    !present -> "Interrupted before the first log was saved"
                    repaired.getOrThrow() > 0 -> "Interrupted · incomplete CSV tail removed"
                    else -> "Interrupted · partial log recovered"
                }
                val edit = history.edit().remove("openLog").putString("sessionResult",result)
                if (present) edit.putString("result:$name",result)
                edit.commit()
                val files = listFiles()
                main.post {
                    report(result)
                    sessions = files
                    managingFiles = false
                }
            }
        }
    }

    fun clearScanExportStatus() {
        scanExportStatus = ""
    }

    fun exportScan(contents: String, destination: Uri) {
        scanExportStatus = "Saving discovery report…"
        thread(name = "Scan-export") {
            val result = runCatching {
                val output = context.contentResolver.openOutputStream(destination) ?: throw IOException()
                output.bufferedWriter().use { it.write(contents) }
            }
            main.post { scanExportStatus = if (result.isSuccess) "Report exported" else "Report export failed" }
        }
    }

    fun recordingResult(name: String) = history.getString("result:$name", null)

    fun analyse(name: String, settings: TripSettings, done: (String) -> Unit) {
        if (name !in sessions || !isTrip(name)) return
        thread(name = "Trip-summary") {
            val report = try {
                tripReport(File(logs, name), settings)
            } catch (_: IOException) {
                "Could not read this recording."
            }
            main.post { done(report) }
        }
    }

    fun readReport(name: String, raw: Boolean): String {
        if (name !in sessions) return "File unavailable"
        val file = if (raw) File(logs, name) else File(reports, name.removeSuffix(".csv") + ".txt")
        return runCatching {
            file.bufferedReader().use { reader ->
                val chars = CharArray(64000)
                val length = reader.read(chars)
                if (length <= 0) "Empty file" else String(chars, 0, length) +
                    if (reader.read() >= 0) "\nPreview limited. Export to view the complete file." else ""
            }
        }.getOrDefault("No saved summary. Open the raw CSV for captured replies.")
    }

    fun canFilter(name: String) = (isSurvey(name) || isVehicleTest(name)) && name in sessions && File(reports, name).isFile

    fun exportParts(name: String, filtered: Boolean = false): List<File> {
        if (name !in sessions || (filtered && !canFilter(name))) return emptyList()
        val base = name.removeSuffix(".csv")
        return buildList {
            add(File(if (filtered) reports else logs, name))
            if (isTrip(name)) {
                for (kind in listOf("gps", "accel", "gyro")) {
                    val csv = File(logs, "$base-$kind.csv")
                    val packed = File(csv.path + ".gz")
                    if (csv.isFile) add(csv)
                    else if (csv.isMotionLog() && packed.isFile) add(packed)
                }
            }
            File(reports, "$base.txt").takeIf { it.isFile }?.let { add(it) }
            for (kind in listOf("events", "blocks", "pairs"))
                File(reports, "$base-$kind.csv").takeIf { it.isFile }?.let { add(it) }
        }
    }

    fun clearExportStatus() {
        if (!managingFiles) exportStatus = ""
    }

    fun export(files: List<File>, destination: Uri, numericOnly: Boolean = false) {
        if (files.isEmpty() || managingFiles) return
        managingFiles = true
        exportStatus = "Saving…"
        thread(name = "Recording-export") {
            val result = runCatching {
                val output = context.contentResolver.openOutputStream(destination) ?: throw IOException()
                output.use {
                    if (numericOnly) writeMeasurements(files.single(), it)
                    else writeRecordingFiles(files, it)
                }
            }
            main.post {
                managingFiles = false
                exportStatus = when {
                    numericOnly && result.exceptionOrNull() is IllegalArgumentException -> "No numeric standard measurements to export."
                    result.isFailure -> "Export failed. Try another location."
                    files.size > 1 -> "Exported ZIP · ${files.size} files"
                    else -> "Exported ${files.single().exportName.substringAfterLast('.').uppercase()}"
                }
            }
        }
    }

    fun deleteRecordings(names: Set<String>, motionOnly: Boolean, done: (completed: Set<String>, removed: Set<String>) -> Unit) {
        if (managingFiles || names.any { it !in sessions || !isRecording(it) }) {
            done(emptySet(), emptySet())
            return
        }
        managingFiles = true
        thread(name = "Recording-delete") {
            val removed = mutableSetOf<String>()
            val completed = names.filterTo(mutableSetOf()) { name ->
                runCatching {
                    val parts = if (motionOnly) exportParts(name).filter { it.isMotionLog() }
                        else (exportParts(name) + exportParts(name, filtered = true)).distinct()
                    // Delete the primary last so interrupted operations can be retried.
                    parts.isNotEmpty() && parts.asReversed().all { file ->
                        (!file.exists() || file.delete()).also { ok ->
                            if (ok && file.parentFile == logs) removed.add(file.name)
                        }
                    }
                }.getOrDefault(false)
            }
            if (!motionOnly && completed.isNotEmpty()) {
                val edit = history.edit()
                for (name in completed) {
                    runCatching { sessionStore.remove(name) }
                    edit.remove("result:$name")
                }
                edit.apply()
            }
            main.post {
                sessions = sessions.filterNot { it in removed }
                managingFiles = false
                done(completed, removed)
            }
        }
    }
}

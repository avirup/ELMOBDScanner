package com.avirup.elmobdscanner

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val File.exportName get() = name.removeSuffix(".gz")
internal fun File.isMotionLog() = exportName.endsWith("-accel.csv") || exportName.endsWith("-gyro.csv")

private fun File.openPayload() = if (extension == "gz") GZIPInputStream(inputStream().buffered()) else inputStream()

// Only called after both sensor writers close. A failed or interrupted conversion
// leaves the plain CSV available. Never rewrite an existing archive.
internal fun compressMotion(csv: File, cache: File): Boolean {
    if (!csv.isMotionLog() || csv.extension != "csv" || !csv.isFile) return false
    val target = File(csv.path + ".gz")
    if (target.exists() || csv.usableSpace < csv.length() + 32L * 1024 * 1024) return false
    return runCatching {
        val temp = File.createTempFile("motion-", ".gz", cache)
        try {
            temp.outputStream().use { sink ->
                GZIPOutputStream(sink.buffered()).use { compressed ->
                    csv.inputStream().use { it.copyTo(compressed) }
                    compressed.finish()
                    compressed.flush()
                    sink.fd.sync()
                }
            }
            if (temp.length() >= csv.length()) return false
            csv.inputStream().use { source ->
                temp.openPayload().use { restored ->
                    val a = ByteArray(32768)
                    val b = ByteArray(a.size)
                    val reader = java.io.DataInputStream(restored)
                    while (true) {
                        val count = source.read(a)
                        if (count < 0) break
                        reader.readFully(b, 0, count)
                        for (i in 0 until count) if (a[i] != b[i]) return false
                    }
                    if (reader.read() != -1) return false
                }
            }
            if (!temp.renameTo(target)) return false
            if (!csv.delete()) {
                target.delete()
                return false
            }
            true
        } finally {
            temp.delete()
        }
    }.getOrDefault(false)
}

// A parked test from a vehicle file.
internal fun isVehicleTest(name: String) = "Z-test-" in name

internal fun isRecording(name: String): Boolean {
    val suffix = name.substringAfter("Z-", "").removeSuffix(".csv")
    return name.endsWith(".csv") && (isTrip(name) || suffix.startsWith("hyundai-") || isVehicleTest(name) ||
        suffix in setOf("before", "after", "faults", "benchmark", "polling-tests", "combined-tests", "optimizer", "research", "verification"))
}

internal data class RecordingPart(val file: File, val bytes: Long = file.length()) {
    val description = when {
        file.name.startsWith("Phone-") && isTrip(file.name) -> "Phone recording summary"
        file.extension == "txt" -> "Diagnostic summary"
        else -> when (file.exportName.substringBeforeLast('.').substringAfterLast('-')) {
            "gps" -> "GPS route and speed"
            "accel" -> "Accelerometer"
            "gyro" -> "Gyroscope"
            "events" -> "Driver event markers"
            "blocks" -> "Block payload bytes"
            "pairs" -> "Paired Hyundai and OBD readings"
            "commands" -> "Request counts and latency"
            else -> "ECU readings and recorded replies"
        }
    }
}

// Read only the edges of large logs. Raw replies can span multiple lines.
private val sampleTime = Regex("""^"20[^"]+","(\d+)","(\d+)",""", RegexOption.MULTILINE)

internal fun durationLabel(file: File): String? = runCatching {
    RandomAccessFile(file, "r").use { input ->
        val buffer = ByteArray(minOf(8192L, input.length()).toInt())
        fun read(offset: Long): String {
            input.seek(offset)
            input.readFully(buffer)
            return String(buffer, Charsets.UTF_8)
        }
        val first = sampleTime.find(read(0))?.groupValues?.get(1)?.toLong() ?: return null
        val last = sampleTime.findAll(read(input.length() - buffer.size)).lastOrNull()
            ?.groupValues?.get(2)?.toLong() ?: return null
        val seconds = (last - first) / 1000
        when {
            last < first -> null
            seconds == 0L -> "<1 s"
            seconds < 60 -> "$seconds s"
            else -> "${seconds / 60} min ${seconds % 60} s"
        }
    }
}.getOrNull()

internal fun writeRecordingFiles(files: List<File>, output: OutputStream) {
    require(files.isNotEmpty())
    if (files.size == 1) {
        files.single().openPayload().use { it.copyTo(output) }
        return
    }
    ZipOutputStream(output.buffered()).use { zip ->
        for (file in files) {
            zip.putNextEntry(ZipEntry(file.exportName))
            file.openPayload().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}

// Export only numeric standard readings with relative time. Raw replies can
// span lines, so never copy the remainder of an input line or free-form labels.
internal fun writeMeasurements(input: File, output: OutputStream) {
    val writer = output.bufferedWriter()
    var start: Long? = null
    var count = 0
    writer.appendLine("elapsed_ms,latency_ms,command,source,signal,value,unit")
    input.forEachLine { line ->
        if (!line.hasSamplePrefix()) return@forEachLine
        val row = line.split("\",\"", limit = 11)
        if (row.size != 11 || row[9] != "valid") return@forEachLine
        val id = row[4]
        val definition = recordedDefinition(id,row[6])?.takeIf { id in measurements } ?: return@forEachLine
        val unit = definition.unit
        val oldTrim = definition.id == "emissions.oxygenTrim1" && row[8] == "V"
        if (unit.isEmpty() || (row[8] != unit && !oldTrim)) return@forEachLine
        val value = row[7].toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@forEachLine
        val sent = row[1].toLongOrNull() ?: return@forEachLine
        val received = row[2].toLongOrNull() ?: return@forEachLine
        if (sent < 0 || received < sent) return@forEachLine
        val origin = start ?: sent.also { start = it }
        if (received < origin) return@forEachLine
        val source = when {
            id == "ATRV" -> "Adapter"
            row[5].matches(responseId) -> row[5]
            else -> "Unknown"
        }
        val label = definition.label
        writer.appendLine("${received-origin},${received-sent},$id,$source,$label,${number(value)},$unit")
        count++
    }
    require(count > 0) { "No numeric measurements" }
    writer.flush()
}

private val responseId = Regex("[0-9A-F]{2,3}|18DAF1[0-9A-F]{2}")

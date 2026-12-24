package com.avirup.elmobdscanner

import java.io.File
import java.io.RandomAccessFile
import java.time.Instant

// UTC is anchored once. Android elapsed realtime includes suspend and is also
// the timestamp domain of sensor events and location fixes.
internal class CaptureClock(val startMs: Long, val origin: Instant) {
    fun utc(ms: Long): Instant = origin.plusMillis(ms - startMs)
    fun sensorUtc(ns: Long): Instant = origin.plusNanos(ns - startMs * 1_000_000)
}

internal class SampleTimes {
    private val last = mutableMapOf<String,Long>()
    fun accept(channel: String, ns: Long): Boolean {
        if (ns <= (last[channel] ?: -1L)) return false
        last[channel] = ns
        return true
    }
}

// An unverified pairing cannot establish continuity across a physical disconnect.
internal fun sameRecordingSource(original: Pairing?, resumed: Pairing?): Boolean =
    original?.key != null && original.key == resumed?.key

// Only the interrupted recording is repaired. Raw ELM responses can contain
// quoted CR/LF and doubled quotes, so a physical newline is not a row boundary.
internal fun repairCsvTail(file: File): Long {
    if (!file.isFile) return 0
    RandomAccessFile(file, "rw").use { input ->
        val size = input.length()
        val buffer = ByteArray(64 * 1024)
        var quoted = false
        var complete = 0L
        var pos = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            for (i in 0 until n) {
                when (buffer[i].toInt()) {
                    34 -> quoted = !quoted
                    10 -> if (!quoted) complete = pos + i + 1
                }
            }
            pos += n
        }
        if (complete < size) {
            input.setLength(complete)
            input.fd.sync()
        }
        return size - complete
    }
}

internal fun recoverRecording(logs: File, reports: File, name: String): Long {
    require(File(name).name == name && isRecording(name))
    val base = name.removeSuffix(".csv")
    val files = listOf(File(logs,name)) +
        listOf("gps","accel","gyro").map { File(logs,"$base-$it.csv") } +
        listOf("events","blocks","pairs").map { File(reports,"$base-$it.csv") }
    return files.sumOf(::repairCsvTail)
}

package com.avirup.elmobdscanner

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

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

internal data class Prompt(val raw: String, val receivedMs: Long)

// One slot per physical socket. Unsolicited prompts cannot be queued as future
// samples. After a timeout only a fresh connection can issue another request.
internal class PromptSlot {
    private var pending: CompletableFuture<Prompt?>? = null
    private var closed = false

    @Synchronized private fun reserve(): CompletableFuture<Prompt?> {
        if (closed || pending != null) throw IOException("Scanner unavailable or busy")
        return CompletableFuture<Prompt?>().also { pending = it }
    }

    @Synchronized fun receive(raw: String, ms: Long) {
        val slot = pending ?: return
        if (raw.isBlank()) return
        pending = null
        slot.complete(Prompt(raw, ms))
    }

    @Synchronized fun close() {
        closed = true
        pending?.complete(null)
        pending = null
    }

    fun exchange(seconds: Long, send: () -> Unit): Prompt {
        val slot = reserve()
        try {
            send()
            return slot.get(seconds, TimeUnit.SECONDS) ?: throw IOException("Scanner disconnected")
        } catch (e: TimeoutException) {
            throw IOException("Scanner prompt timed out", e)
        } finally {
            if (!slot.isDone) close()
        }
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
    require(File(name).name == name && isTrip(name))
    val base = name.removeSuffix(".csv")
    val files = listOf(File(logs,name)) +
        listOf("gps","accel","gyro").map { File(logs,"$base-$it.csv") } +
        listOf("events","blocks","pairs").map { File(reports,"$base-$it.csv") }
    return files.sumOf(::repairCsvTail)
}

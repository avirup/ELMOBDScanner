package com.avirup.elmobdscanner

import android.os.SystemClock
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue

internal data class Marker(val name: String, val utc: Instant, val elapsedMs: Long, val sessionMs: Long)

// Timestamp on tap, then write on the scanner worker. Marker rows never consume a polling slot.
internal class MarkerLog(private val clock: CaptureClock) {
    private val pending = ConcurrentLinkedQueue<Marker>()

    fun mark(name: String, now: Long = SystemClock.elapsedRealtime(), utc: Instant = clock.utc(now)): Marker {
        return Marker(name, utc, now, now - clock.startMs).also { pending.add(it) }
    }

    fun drain(file: File) {
        if (pending.isEmpty()) return
        file.parentFile?.mkdirs()
        val header = !file.exists()
        file.outputStreamAppend().use { out ->
            if (header) out.appendLine("utc,elapsed_ms,session_ms,event")
            while (true) {
                val m = pending.poll() ?: break
                out.appendLine("${m.utc},${m.elapsedMs},${m.sessionMs},\"${m.name.replace("\"", "\"\"")}\"")
            }
        }
    }

    private fun File.outputStreamAppend() = java.io.FileOutputStream(this, true).bufferedWriter()
}

// Exactly one ECU gives a valid speed, and it is zero.
internal fun Transaction.stationary() = command == "010D" &&
    samples.singleOrNull { it.quality == "valid" }?.value?.toDoubleOrNull() == 0.0

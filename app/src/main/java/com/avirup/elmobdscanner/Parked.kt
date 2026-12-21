package com.avirup.elmobdscanner

import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue

internal data class Marker(val name: String, val utc: Instant, val elapsedMs: Long, val sessionMs: Long)

// Timestamp on tap, then write on the scanner worker. Marker rows never consume a polling slot.
internal class MarkerLog(private val start: Long) {
    private val pending = ConcurrentLinkedQueue<Marker>()

    fun mark(name: String, now: Long = SystemClock.elapsedRealtime(), utc: Instant = Instant.now()): Marker {
        return Marker(name, utc, now, now - start).also { pending.add(it) }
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

internal fun Transaction.stationary() = samples.singleOrNull {
    it.source == "7E8" && it.quality == "valid" && command == "010D"
}?.value?.toDoubleOrNull() == 0.0

// Keep normal drive profiles unchanged. Only a verified, stationary Eon can start this loop.
internal fun parkedCapture(stopped: () -> Boolean, ask: (String) -> Transaction): String {
    fun adapter(cmd: String) = ask(cmd).samples.singleOrNull()?.value?.uppercase()
    if (adapter("ATDPN") !in setOf("6", "A6")) return "Requires CAN protocol 6"
    if (stopped()) return "Cancelled"
    if (ask("0904").samples.singleOrNull { it.source == "7E8" }?.value != "GSHA-CI48FS04500")
        return "Eon calibration unavailable or different"
    if (stopped()) return "Cancelled"
    if (!ask("010D").stationary()) return "Stopped · speed unavailable or vehicle moving"
    var rounds = 0
    var referenceIndex = 0
    var samples = 0
    val refs = listOf("010B","0104","0111","0106","0105","010F","0114","010E","0103","011F","012E","0145")
    try {
        if (adapter("ATSH7E0") != "OK") return "Scanner refused engine addressing"
        while (!stopped()) {
            if (!ask("010D").stationary()) return "Stopped · speed unavailable or vehicle moving"
            val block = blockCycle[rounds % blockCycle.size]
            val batch = listOf("010C", if (rounds % 3 == 0) "0142" else "0104",
                if (block == "2104") "010B" else refs[referenceIndex++ % refs.size], block)
            for (cmd in batch) {
                if (stopped()) break
                val tx = ask(cmd)
                if (cmd == block && blockData(cmd, tx.raw) != null) samples++
            }
            rounds++
        }
    } finally {
        if (adapter("ATSH7DF") != "OK") throw IOException("Address restore failed. Reconnect.")
    }
    return "Parked recording stopped · $samples block replies"
}

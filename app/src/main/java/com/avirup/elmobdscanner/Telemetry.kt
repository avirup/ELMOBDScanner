package com.avirup.elmobdscanner

import java.io.Writer
import java.time.Instant
import java.math.BigDecimal
import java.math.RoundingMode

internal data class Reading(
    val signal: String,
    val source: String,
    val value: String,
    val unit: String,
    val quality: String = "valid"
)

internal fun number(value: Double) = BigDecimal.valueOf(value)
    .setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

internal fun readings(command: String, raw: String): List<Reading> {
    val pid = command.takeIf { it.startsWith("01") }?.drop(2)?.toIntOrNull(16)
    val definition = measurements[command]
    val label = definition?.label ?: command
    val lines = raw.lines().map { it.trim().uppercase() }
    if (pid == null) {
        if (command != "ATRV") return listOf(Reading(command, "Unknown", "", "", "unknown command"))
        val volts = lines.firstOrNull { it.matches(Regex("""[0-9]{1,2}(\.[0-9]+)?\s*V""")) }
        if (volts != null) return listOf(Reading(label, "Adapter", volts.dropLast(1).trim(), "V"))
    } else {
        val size = definition?.bytes ?: return listOf(Reading(label, "Unknown", "", "", "unknown PID"))
        val decoded = lines.mapNotNull { frame(it, pid, size) }
        // Two headerless responders cannot safely be collapsed into one ECU.
        if (decoded.size > 1 && decoded.any { it.source == null })
            return listOf(Reading(label,"Unknown","","","Ambiguous responders"))
        val frames = decoded.distinct()
        if (frames.groupBy { it.source }.any { it.value.size > 1 })
            return listOf(Reading(label,"Unknown","","","Conflicting replies"))
        if (frames.isNotEmpty()) return frames.mapIndexed { index, frame ->
            val source = frame.source ?: "Unknown ${index + 1}"
            definition.decode(frame.payload, source)
        }.flatten()
    }
    val error = lines.firstOrNull {
        it in setOf("NO DATA", "STOPPED", "ERROR", "CAN ERROR", "UNABLE TO CONNECT", "?")
    } ?: "Invalid response"
    return listOf(Reading(label, if (pid == null) "Adapter" else "Unknown", "", "", error))
}

// One wire transaction owns the UTC timestamp, latency and raw reply.
// Every row retains both monotonic times as the join key, including calculated rows.
internal class SessionCsv(out: Writer) : java.io.FilterWriter(out) {
    private var previous: Transaction? = null
    fun first(tx: Transaction): Boolean {
        val old = previous
        previous = tx
        return old == null || old.utc != tx.utc || old.startMs != tx.startMs || old.endMs != tx.endMs
    }
}

internal data class Transaction(
    val command: String, val startMs: Long, val endMs: Long,
    val raw: String, val samples: List<Reading>, val utc: Instant = Instant.now()
) {
    @JvmOverloads fun appendTo(writer: Writer, stage: String, flush: Boolean = true) {
        for ((index,sample) in samples.withIndex()) {
            val first = if (writer is SessionCsv) writer.first(this) else index == 0
            val fields = listOf(if (first || writer !is SessionCsv) utc else "", startMs, endMs,
                if (first || writer !is SessionCsv) endMs - startMs else "", command, sample.source,
                sample.signal, sample.value, sample.unit, sample.quality, if (first) raw else "", stage)
            writer.write(fields.joinToString(",", postfix = "\r\n") {
                "\"" + it.toString().replace("\"", "\"\"") + "\""
            })
        }
        if (flush) writer.flush()
    }

    companion object {
        const val HEADER = "response_utc,request_elapsed_ms,response_elapsed_ms,latency_ms,command,source,signal,value,unit,quality,raw_reply,stage\r\n"
    }
}

// Legacy rows always have UTC. A continuation begins with an empty quoted field.
internal fun String.hasSamplePrefix() = startsWith("\"20") || startsWith("\"\",\"")

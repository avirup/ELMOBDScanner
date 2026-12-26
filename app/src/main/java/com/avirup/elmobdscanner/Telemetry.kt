package com.avirup.elmobdscanner

import java.io.Writer
import java.time.Instant
import java.math.BigDecimal
import java.math.RoundingMode

/*
 * From the adapter's text to readings, and from readings to the trip file.
 *
 *   Reading      one value with its name, unit, source and quality
 *   readings()   turns a raw reply such as "41 0C 1A F8" into readings
 *   Transaction  one command with its times, raw reply and the readings it gave
 *   SessionCsv   the trip file, where each reading becomes one row
 */

/**
 * One value, ready to show or save. For example RPM, from ECU 7E8, 1726, rpm, valid.
 *
 * A reading is also made when there is no value. Then [value] is empty and [quality] says why.
 * That keeps "the engine is at 0 rpm" separate from "we do not know the engine speed", which
 * would be impossible if a missing value were stored as 0.
 */
internal data class Reading(
    /** The name shown to people, such as "RPM". */
    val signal: String,
    /** Who said it: an ECU's address such as "7E8", "Adapter", or "Unknown" if nothing told us. */
    val source: String,
    /** Text, because some readings are words such as "Closed loop". Empty means no value. */
    val value: String,
    val unit: String,
    /** "valid", or the reason there is no usable value, such as "NO DATA". */
    val quality: String = "valid"
)

/**
 * Writes a number as plain text with at most 5 decimals and no trailing zeros: 12.50 becomes
 * "12.5". Always uses a point, never a comma or a form such as 1E+6, so any program can read it.
 */
internal fun number(value: Double) = BigDecimal.valueOf(value)
    .setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/**
 * Turns the reply to one command into readings. The list is never empty: if the reply cannot be
 * used, it holds one reading whose quality gives the reason.
 *
 * A request for a standard reading is "01" plus a two digit code, the PID (parameter ID). 010C
 * asks for PID 0C, engine speed. In the reply, 41 means "answer to 01" and the PID is repeated:
 *
 *     41 0C 1A F8         1A F8 is the value
 *     7E8 04 41 0C 1A F8  the same, with the sender (7E8) and the length (4 bytes) in front
 *
 * This handles one PID at a time. Grouped requests such as 010C0D0B are decoded by decodeCan in
 * ResponseDecoding.kt.
 */
internal fun readings(command: String, raw: String): List<Reading> {
    // The PID as a number, or null if this is not a standard request. 16 means hexadecimal.
    val pid = command.takeIf { it.startsWith("01") }?.drop(2)?.toIntOrNull(16)
    // What we know about this command: its name, unit, size and formula. See MeasurementCatalogue.kt.
    val definition = measurements[command]
    val label = definition?.label ?: command
    val lines = raw.lines().map { it.trim().uppercase() }
    if (pid == null) {
        // ATRV, the battery voltage, is the only reading that comes from the adapter itself. It is
        // already readable text such as "13.8V". The pattern means: one or two digits, perhaps a
        // point and more digits, perhaps a space, then V.
        if (command != "ATRV") return listOf(Reading(command, "Unknown", "", "", "unknown command"))
        val volts = lines.firstOrNull { it.matches(Regex("""[0-9]{1,2}(\.[0-9]+)?\s*V""")) }
        if (volts != null) return listOf(Reading(label, "Adapter", volts.dropLast(1).trim(), "V"))
    } else {
        val size = definition?.bytes ?: return listOf(Reading(label, "Unknown", "", "", "unknown PID"))
        // Keep only the lines that are a complete, correct answer to this PID. frame() returns null
        // for anything else, and mapNotNull drops those.
        val decoded = lines.mapNotNull { frame(it, pid, size) }
        // Two headerless responders cannot safely be collapsed into one ECU.
        if (decoded.size > 1 && decoded.any { it.source == null })
            return listOf(Reading(label,"Unknown","","","Ambiguous responders"))
        // Exact repeats are harmless. One ECU giving two different answers is not: we cannot tell
        // which is right, so use neither.
        val frames = decoded.distinct()
        if (frames.groupBy { it.source }.any { it.value.size > 1 })
            return listOf(Reading(label,"Unknown","","","Conflicting replies"))
        // Two named ECUs may both answer. Each keeps its own reading. decode() applies the formula and
        // can return more than one reading, so flatten() joins the lists into one.
        if (frames.isNotEmpty()) return frames.mapIndexed { index, frame ->
            val source = frame.source ?: "Unknown ${index + 1}"
            definition.decode(frame.payload, source)
        }.flatten()
    }
    // Nothing usable. Pass on the adapter's own explanation if it gave one.
    val error = lines.firstOrNull {
        it in setOf("NO DATA", "STOPPED", "ERROR", "CAN ERROR", "UNABLE TO CONNECT", "?")
    } ?: "Invalid response"
    return listOf(Reading(label, if (pid == null) "Adapter" else "Unknown", "", "", error))
}

/**
 * The writer for a trip or test file. It is an ordinary text writer that also remembers the last
 * transaction, so details shared by several rows are written only once.
 *
 * One reply can give several rows, such as RPM and speed from a grouped request. The date, the
 * latency and the raw reply belong to the whole reply, so only its first row has them. Every row
 * still has both elapsed times, including calculated rows. Rows with the same pair of times came
 * from the same reply, which is how to match them up again later.
 */
internal class SessionCsv(out: Writer) : java.io.FilterWriter(out) {
    private var previous: Transaction? = null

    /**
     * True if [tx] is a different reply from the one asked about last time. Asking also makes
     * [tx] the "last one", so a second call with the same transaction gives false.
     */
    fun first(tx: Transaction): Boolean {
        val old = previous
        previous = tx
        return old == null || old.utc != tx.utc || old.startMs != tx.startMs || old.endMs != tx.endMs
    }
}

/**
 * One command with everything known about it: when it was sent and answered, the raw reply, and
 * the readings decoded from it. A ScannerExchange is only what travelled over Bluetooth. This adds
 * the meaning and the date, and is what the rest of the app shows, checks and saves.
 *
 * [startMs] and [endMs] count from when the phone started, like the times in ScannerExchange.
 * [utc] is the date and time of the reply in UTC, which is the same in every time zone.
 */
internal data class Transaction(
    val command: String, val startMs: Long, val endMs: Long,
    val raw: String, val samples: List<Reading>, val utc: Instant = Instant.now()
) {
    /**
     * Writes one row for each reading. [stage] says which part of the trip or test this was, such
     * as "live". [flush] pushes the text to the file straight away. When several transactions are
     * written together, the caller passes false and flushes once at the end.
     */
    @JvmOverloads fun appendTo(writer: Writer, stage: String, flush: Boolean = true) {
        for ((index,sample) in samples.withIndex()) {
            // In a trip file, "first" means the first row of the reply, even if a group was split
            // into several transactions. Other writers get the date and latency on every row.
            val first = if (writer is SessionCsv) writer.first(this) else index == 0
            val fields = listOf(if (first || writer !is SessionCsv) utc else "", startMs, endMs,
                if (first || writer !is SessionCsv) endMs - startMs else "", command, sample.source,
                sample.signal, sample.value, sample.unit, sample.quality, if (first) raw else "", stage)
            // CSV puts a comma between columns. Quotes around each value keep commas and line breaks
            // inside it from being mistaken for a new column or row. A quote inside a value is
            // written twice, which is how CSV marks one that belongs to the text.
            writer.write(fields.joinToString(",", postfix = "\r\n") {
                "\"" + it.toString().replace("\"", "\"\"") + "\""
            })
        }
        if (flush) writer.flush()
    }

    companion object {
        // The first line of the file: the column names, in the same order as "fields" above.
        const val HEADER = "response_utc,request_elapsed_ms,response_elapsed_ms,latency_ms,command,source,signal,value,unit,quality,raw_reply,stage\r\n"
    }
}

/**
 * True if this line of a trip file is the start of a row. A raw reply can contain line breaks, so
 * one row may cover several lines, and code reading the file must skip the extra ones.
 *
 * A row starts with a year such as "2026, or with an empty date if it continues the reply above.
 * In files from older versions every row has a date.
 */
internal fun String.hasSamplePrefix() = startsWith("\"20") || startsWith("\"\",\"")

package com.avirup.elmobd.recording

import java.io.OutputStream
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Only elapsed times and measurement data leave the app. No free text from the driver or raw bytes.
internal fun TripHistory.export(trip: Journey, output: OutputStream) {
    val signals = signals(trip)
    val byPart = signals.flatMap { signal -> signal.parts.map { it to signal } }.toMap()
    fun csv(writer: Writer) {
        // Without this mark Excel misreads the degree sign.
        writer.write("\uFEFFelapsed_ms,ecu,id,name,value,text,unit,state,channel,confirmed,connection,gap_before\r\n")
        rows(trip, null) { row -> writer.write(csvRow(row, byPart.getValue(row.channel))) }
        writer.flush()
    }
    ZipOutputStream(output).use { archive ->
        archive.putNextEntry(ZipEntry("readings.csv"))
        csv(archive.bufferedWriter())
        archive.closeEntry()
        archive.putNextEntry(ZipEntry("trip.csv"))
        archive.write("duration_ms,end_reason,gaps\r\n${trip.duration},${trip.reason},${trip.gaps}\r\n".toByteArray())
        archive.closeEntry()
        archive.putNextEntry(ZipEntry("polling.csv"))
        val writer = archive.bufferedWriter()
        writer.write("elapsed_ms,connection,active_ms,groups,complete_groups,success_ratio,values,values_per_second,retries,fallback_ms\r\n")
        polling(trip) { at, connection, h ->
            writer.write(listOf(at, connection, h.activeMs, h.groups, h.complete, h.successRate ?: "",
                h.values, h.valuesPerSecond ?: "", h.retries, h.fallbackMs).joinToString(",", postfix = "\r\n"))
        }
        writer.flush()
        archive.closeEntry()
    }
}

private fun cell(text: String): String {
    val safe = if (text.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$text" else text
    return "\"" + safe.replace("\"", "\"\"") + "\""
}

internal fun csvRow(row: ReadingRow, signal: Signal) = listOf(
    row.time, cell(signal.ecu), cell(signal.field), cell(signal.name),
    (if (signal.numeric) row.value else row.value?.toLong()) ?: "",
    if (signal.numeric || row.value == null) "" else cell(signal.labels.of(row.value.toLong())), cell(signal.unit),
    row.outcome, signal.key, signal.confirmed, row.connection, row.gap
).joinToString(",", postfix = "\r\n")

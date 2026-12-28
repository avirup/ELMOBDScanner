package com.avirup.elmobd.recording

import java.io.OutputStream
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Only elapsed times and measurement data leave the app. No free text from the driver or raw bytes.
internal fun TripHistory.export(trip: Journey, channel: Long?, zip: Boolean, output: OutputStream) {
    val signals = signals(trip)
    val chosen = channel?.let { key -> signals.first { it.key == key } }
    val byPart = signals.flatMap { signal -> signal.parts.map { it to signal } }.toMap()
    fun csv(writer: Writer) {
        // Without this mark Excel misreads the degree sign.
        writer.write("\uFEFFelapsed_ms,ecu,id,name,value,text,unit,state,channel,confirmed,connection,gap_before\r\n")
        rows(trip, chosen) { row -> writer.write(csvRow(row, byPart.getValue(row.channel))) }
        writer.flush()
    }
    if (!zip) return csv(output.bufferedWriter())
    ZipOutputStream(output).use { archive ->
        archive.putNextEntry(ZipEntry("readings.csv"))
        csv(archive.bufferedWriter())
        archive.closeEntry()
        archive.putNextEntry(ZipEntry("trip.csv"))
        archive.write("duration_ms,end_reason,gaps\r\n${trip.duration},${trip.reason},${trip.gaps}\r\n".toByteArray())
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

package com.avirup.elmobd.recording

import java.io.OutputStream
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Only elapsed times and measurement data leave the app. No free text from the driver or raw bytes.
internal fun TripHistory.export(trip: Journey, channel: Long?, zip: Boolean, output: OutputStream) {
    val signals = signals(trip).associateBy { it.key }
    fun csv(writer: Writer) {
        writer.write("elapsed_ms,ecu,id,name,value,unit,state,channel,confirmed,connection,gap_before\r\n")
        rows(trip, channel) { row -> writer.write(csvRow(row, signals.getValue(row.channel))) }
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
    row.time, cell(signal.ecu), cell(signal.field), cell(signal.name), row.value ?: "", cell(signal.unit),
    row.outcome, signal.key, signal.confirmed, row.connection, row.gap
).joinToString(",", postfix = "\r\n")

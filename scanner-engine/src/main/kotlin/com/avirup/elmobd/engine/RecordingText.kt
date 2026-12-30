package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.vehicles.CarRecord

// What must never leave the phone about a saved car.
val CarRecord.privateIds get() = listOfNotNull(vin, engineSerial?.value, garage.registration.filterNot { it.isWhitespace() }.ifEmpty { null })

// The same for what a car has said on this connection.
internal val DiscoveryResult.privateIds get() = ecus.flatMap { listOf(identity.vin(it), identity.serial(it)) }
    .mapNotNull { (it as? Evidence.Known)?.value }

// Finds private IDs in the bytes of a block. A piece of six characters already counts, and so does anything that reads
// like a VIN. An ID in an unusual code cannot be recognised.
internal class PrivateBytes(ids: Collection<String>) {
    private val pieces = ids.map { id -> id.map { it.uppercaseChar() }.joinToString("") }.filter { it.length >= SHORTEST }
        .flatMap { it.windowed(minOf(PIECE, it.length)) }.toSet()

    // Null for a byte that is hidden.
    fun hide(raw: List<Int>): List<Int?> {
        val text = raw.map { it.toChar().uppercaseChar() }.joinToString("")
        val hidden = BooleanArray(raw.size)
        for (match in vin.findAll(text)) match.range.forEach { hidden[it] = true }
        for (piece in pieces) {
            var at = text.indexOf(piece)
            while (at >= 0) {
                for (i in piece.indices) hidden[at + i] = true
                at = text.indexOf(piece, at + 1)
            }
        }
        return raw.mapIndexed { i, byte -> byte.takeIf { !hidden[i] } }
    }

    private val whole = ids.map { it.uppercase() }.filter { it.length >= SHORTEST }

    // The last check of a finished text. Pieces without a letter do not count, because a measured number can look the same.
    fun isIn(text: String): Boolean {
        val upper = text.uppercase()
        return pieces.any { piece -> piece.any { it.isLetter() } && piece.length >= PIECE && piece in upper } ||
            whole.any { Regex("(?<![A-Z0-9])" + Regex.escape(it) + "(?![A-Z0-9])").containsMatchIn(upper) } ||
            vin.findAll(upper).any { match -> match.value.any(Char::isDigit) && match.value.any(Char::isLetter) }
    }

    private companion object {
        const val PIECE = 6
        const val SHORTEST = 4
        val vin = Regex("[A-HJ-NPR-Z0-9]{17,}")
    }
}

// One line for each reply. The driver's own words and the name of the car stay on the phone. Always the same number
// format, because another program reads it (R27).
internal fun recordingText(recording: BlockRecording, replies: List<RecordedReply>, ids: PrivateBytes): String = buildString {
    appendLine("# ELM OBD 2 Playground recording, format 1. XX is a private byte.")
    appendLine("# duration_ms=${recording.durationMs}, end=${recording.end.name}, gaps=${recording.gaps}")
    appendLine("sent_ms,received_ms,connection,ecu,request,outcome,bytes")
    for (reply in replies) {
        val bytes = ids.hide(reply.raw).joinToString("") { it?.let { byte -> byte.toString(16).uppercase().padStart(2, '0') } ?: "XX" }
        appendLine("${reply.sentMs},${reply.receivedMs},${reply.connection},${reply.ecu},${reply.wire},${reply.event ?: reply.outcome?.name ?: "Unknown"},$bytes")
    }
}

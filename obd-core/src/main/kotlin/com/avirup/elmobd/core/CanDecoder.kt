package com.avirup.elmobd.core

// Joins the replies of protocols 6 to 9 (ISO 15765) into messages. The adapter's headers must be on (ATH1).
// It says what arrived and from which ECU. Whether that answers the request is decided later.
object CanDecoder {
    private val hex = Regex("[0-9A-F]+")

    private class Frame(val ecu: String, val bytes: List<Int>)

    // A long message that is still arriving, with the numbers of the lines it came from.
    private class Partial(val length: Int, start: List<Int>, line: Int) {
        val bytes = start.toMutableList()
        val lines = mutableListOf(line)
        var next = 1
    }

    fun decode(protocol: Protocol, lines: List<String>): BusReply {
        val idDigits = when (protocol.framing) {
            Framing.Can11 -> 3
            Framing.Can29 -> 8
            else -> return BusReply(emptyList(), lines)
        }
        val messages = mutableListOf<EcuMessage>()
        val used = mutableSetOf<Int>()
        // Kept for each ECU, because their long replies can arrive mixed together.
        val partials = mutableMapOf<String, Partial>()

        for ((number, line) in lines.withIndex()) {
            val frame = parse(line, idDigits) ?: continue
            val kind = frame.bytes[0] shr 4
            val low = frame.bytes[0] and 15
            if (kind == 2) {
                val partial = partials[frame.ecu] ?: continue
                val data = frame.bytes.drop(1)
                val missing = partial.length - partial.bytes.size
                // A gap or a cut line would shift every later byte, so the whole message is given up.
                if (low != partial.next || data.size < minOf(7, missing)) {
                    partials.remove(frame.ecu)
                    continue
                }
                partial.bytes += data.take(missing)
                partial.lines += number
                partial.next = (low + 1) % 16
                if (partial.bytes.size == partial.length) {
                    messages += EcuMessage(frame.ecu, partial.bytes)
                    used += partial.lines
                    partials.remove(frame.ecu)
                }
                continue
            }
            // Anything else ends an unfinished message from the same ECU.
            partials.remove(frame.ecu)
            if (kind == 0 && low in 1..7 && frame.bytes.size > low) {
                messages += EcuMessage(frame.ecu, frame.bytes.subList(1, low + 1))
                used += number
            } else if (kind == 1 && frame.bytes.size == 8) {
                val length = low * 256 + frame.bytes[1]
                // Seven bytes or fewer fit in a single line, so a long message is never that short.
                if (length > 7) partials[frame.ecu] = Partial(length, frame.bytes.drop(2), number)
            }
        }
        return BusReply(messages, lines.filterIndexed { number, _ -> number !in used })
    }

    // Null when the line is not an address followed by one to eight whole bytes.
    private fun parse(line: String, idDigits: Int): Frame? {
        val text = line.squeezed()
        val digits = text.length - idDigits
        if (!hex.matches(text) || digits !in 2..16 || digits % 2 != 0) return null
        // The first digit of an address is limited by its 11 or 29 bits. Data without a header fails here.
        if (text[0] > (if (idDigits == 3) '7' else '1')) return null
        return Frame(text.take(idDigits), text.drop(idDigits).chunked(2).map { it.toInt(16) })
    }
}

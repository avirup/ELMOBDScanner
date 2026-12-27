package com.avirup.elmobd.core

// Joins the replies of protocols 6 to 9 (ISO 15765) into messages. The adapter's headers must be on (ATH1).
// It says what arrived and from which ECU. Whether that answers the request is decided later.
object CanDecoder {
    private const val FRAME_BYTES = 8
    private const val BYTE = "[0-9A-Fa-f]{2}"
    private val can11 = Regex("^[0-7]$BYTE")
    private val can29 = Regex("^[01][0-9A-Fa-f](?: *$BYTE){3}")

    // A long message that is still arriving, with the numbers of the lines it came from.
    private class Partial(val length: Int, start: List<Int>, line: Int) {
        val bytes = start.toMutableList()
        val lines = mutableListOf(line)
        var next = 1
    }

    fun decode(protocol: Protocol, lines: List<String>): BusReply {
        val header = when (protocol.framing) {
            Framing.Can11 -> can11
            Framing.Can29 -> can29
            else -> return BusReply.rejected(protocol, lines)
        }
        val parts = arrayOfNulls<BusPart>(lines.size)
        // Only materialise damaged frames once we know which fragments were consumed.
        val pending = arrayOfNulls<String>(lines.size)
        // Kept for each ECU, because their long replies can arrive mixed together.
        val partials = mutableMapOf<String, Partial>()

        for ((number, line) in lines.withIndex()) {
            val text = line.trim(' ')
            val address = header.find(text)?.value
            if (address == null) {
                parts[number] = UnreadableLine(line)
                continue
            }
            val compact = if (address.length == protocol.framing.canDigits) address else address.replace(" ", "")
            val ecu = compact.uppercase()
            // Only a valid continuation can keep this ECU's unfinished message alive.
            val partial = partials.remove(ecu)
            pending[number] = ecu
            val bytes = ArrayList<Int>(FRAME_BYTES)
            if (!text.readWholeBytes(FRAME_BYTES, bytes, address.length)) continue
            val kind = bytes[0] shr 4
            val low = bytes[0] and 15
            if (kind == 2) {
                if (partial == null) continue
                val needed = minOf(FRAME_BYTES - 1, partial.length - partial.bytes.size)
                // A gap or a cut line would shift every later byte, so the whole message is given up.
                if (low != partial.next || bytes.size <= needed) continue
                partial.bytes += bytes.subList(1, needed + 1)
                partial.lines += number
                partial.next = (low + 1) % 16
                if (partial.bytes.size == partial.length) {
                    partial.lines.forEach { pending[it] = null }
                    parts[number] = EcuMessage(ecu, partial.bytes)
                } else {
                    partials[ecu] = partial
                }
                continue
            }
            if (kind == 0 && low in 1 until FRAME_BYTES && bytes.size > low) {
                parts[number] = EcuMessage(ecu, bytes.subList(1, low + 1))
            } else if (kind == 1 && bytes.size == FRAME_BYTES) {
                val length = low * 256 + bytes[1]
                // Seven bytes or fewer fit in a single line, so a long message is never that short.
                if (length >= FRAME_BYTES) partials[ecu] = Partial(length, bytes.subList(2, bytes.size), number)
            }
        }
        return BusReply(protocol) {
            for (i in parts.indices) {
                val part = parts[i]
                if (part != null) add(part)
                else pending[i]?.let { add(UnreadableLine(lines[i], it)) }
            }
        }
    }
}

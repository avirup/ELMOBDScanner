package com.avirup.elmobd.core

// Reads the replies of protocols 1 to 5. The adapter's headers must be on (ATH1), which also shows checksums.
// Each line is one message. Joining the numbered parts of a long answer belongs to the request it answers.
object SerialDecoder {
    // Replies are addressed to every scan tool (6B) or to this one (F1).
    private const val ALL_TOOLS = 0x6B
    private const val THIS_TOOL = 0xF1

    fun decode(protocol: Protocol, lines: List<String>): BusReply {
        val limit = protocol.maxMessageBytes + when (protocol.framing) {
            Framing.J1850, Framing.Iso9141 -> 4 // header and checksum
            Framing.Kwp -> 5 // extended header and checksum
            else -> return BusReply.rejected(protocol, lines)
        }
        return BusReply(protocol) { lines.mapTo(this) { read(protocol, it, limit) } }
    }

    private fun read(protocol: Protocol, line: String, limit: Int): BusPart {
        val all = ArrayList<Int>(minOf(limit, line.length / 2))
        val complete = line.readWholeBytes(limit, all)
        if (all.size < 3 || !validHeader(protocol, all)) return UnreadableLine(line)
        val ecu = "%02X".format(all[2])
        if (!complete || all.size < 5) return UnreadableLine(line, ecu)
        val body = all.subList(0, all.lastIndex)
        val checksum = if (protocol.framing == Framing.J1850) crc(body) else body.sum() and 0xFF
        if (checksum != all.last()) return UnreadableLine(line, ecu)

        var start = 3
        if (protocol.framing == Framing.Kwp) {
            val short = body[0] and 0x3F
            val length = if (short == 0) body[start++] else short
            if (length == 0 || body.size - start != length) return UnreadableLine(line, ecu)
        }
        return EcuMessage(ecu, body.subList(start, body.size))
    }

    // Standard OBD replies. KWP uses physical addressing (10xxxxxx) back to the tester.
    private fun validHeader(protocol: Protocol, bytes: List<Int>): Boolean = when (protocol) {
        Protocol.J1850Pwm -> bytes[0] == 0x41 && bytes[1] == ALL_TOOLS
        Protocol.J1850Vpw, Protocol.Iso9141 -> bytes[0] == 0x48 && bytes[1] == ALL_TOOLS
        Protocol.KwpSlowStart, Protocol.KwpFastStart -> bytes[0] in 0x80..0xBF && bytes[1] == THIS_TOOL
        else -> false
    }

    // The SAE J1850 check byte, confirmed on the two replies printed in the ELM327 data sheet.
    private fun crc(bytes: List<Int>): Int {
        var crc = 0xFF
        for (byte in bytes) {
            crc = crc xor byte
            repeat(8) { crc = if (crc and 0x80 != 0) (crc shl 1 xor 0x1D) and 0xFF else crc shl 1 }
        }
        return crc xor 0xFF
    }
}

package com.avirup.elmobd.core

// Reads the replies of protocols 1 to 5. The adapter's headers must be on (ATH1), which also shows checksums.
// Each line is one message. Joining the numbered parts of a long answer belongs to the request it answers.
object SerialDecoder {
    // Replies are addressed to every scan tool (6B) or to this one (F1).
    private const val ALL_TOOLS = 0x6B
    private const val THIS_TOOL = 0xF1

    fun decode(protocol: Protocol, lines: List<String>): BusReply {
        val messages = mutableListOf<EcuMessage>()
        val unreadable = mutableListOf<String>()
        for (line in lines) {
            val message = read(protocol.framing, line)
            if (message == null) unreadable.add(line) else messages.add(message)
        }
        return BusReply(messages, unreadable)
    }

    private fun read(framing: Framing, line: String): EcuMessage? {
        val all = line.trim(' ').wholeBytes() ?: return null
        // Three header bytes, at least one data byte and the checksum.
        if (all.size < 5) return null
        val body = all.dropLast(1)
        val checksum = when (framing) {
            Framing.J1850 -> crc(body)
            Framing.Iso9141, Framing.Kwp -> body.sum() and 0xFF
            Framing.Can11, Framing.Can29 -> return null
        }
        if (checksum != all.last()) return null
        val data = (if (framing == Framing.Kwp) kwpData(body) else plainData(body)) ?: return null
        return EcuMessage("%02X".format(body[2]), data)
    }

    // Priority, target and source. The length is not sent, so a lost zero byte can still pass the ISO 9141
    // checksum. Whoever knows the request must check the length.
    private fun plainData(body: List<Int>): List<Int>? =
        body.drop(3).takeIf { (body[1] == ALL_TOOLS || body[1] == THIS_TOOL) && it.size <= 7 }

    // The first byte holds the length. If that is zero, a fourth header byte holds it.
    private fun kwpData(body: List<Int>): List<Int>? {
        val short = body[0] and 0x3F
        val start = if (short == 0) 4 else 3
        val length = if (short == 0) body[3] else short
        // Without the top bit, the message has no addresses.
        val addressed = body[0] >= 0x80 && body[1] == THIS_TOOL
        return body.drop(start).takeIf { addressed && length > 0 && it.size == length }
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

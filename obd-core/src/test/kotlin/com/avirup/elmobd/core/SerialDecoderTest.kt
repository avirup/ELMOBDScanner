package com.avirup.elmobd.core

import kotlin.test.*

// The two J1850 lines with BE 3E and 80 10 are printed in the ELM327 data sheet. The others follow the standards.
class SerialDecoderTest {
    private fun decode(protocol: Protocol, vararg lines: String) = SerialDecoder.decode(protocol, lines.toList())

    private val good = listOf(
        Triple(Protocol.J1850Vpw, "48 6B 10 41 00 BE 3E B8 11 FA", "10 4100BE3EB811"),
        Triple(Protocol.J1850Pwm, "41 6B 10 41 05 7B 4A", "10 41057B"),
        Triple(Protocol.Iso9141, "48 6B 10 41 00 BE 3E B8 11 C9", "10 4100BE3EB811"),
        Triple(Protocol.KwpSlowStart, "86 F1 10 41 00 BE 3E B8 11 8D", "10 4100BE3EB811"),
        // The length is in a byte of its own.
        Triple(Protocol.KwpFastStart, "80 F1 10 06 41 00 BE 3E B8 11 8D", "10 4100BE3EB811"),
        Triple(Protocol.KwpFastStart, "83 F1 11 7F 01 12 17", "11 7F0112"))

    @Test fun readsEveryLayout() {
        for ((protocol, line, message) in good) for (text in listOf(line, line.replace(" ", ""), " ${line.lowercase()} ")) {
            val reply = decode(protocol, text)
            assertEquals(listOf(message), reply.text(), "$protocol")
            assertTrue(reply.unreadable.isEmpty())
        }
    }

    @Test fun keepsEveryEcuAndReportsTheDamagedLine() {
        val bad = "48 6B 28 41 00 80 <DATA ERROR"
        val reply = decode(Protocol.J1850Vpw, "48 6B 10 41 00 BE 3E B8 11 FA", bad, "48 6B 18 41 00 80 10 80 00 C0")
        assertEquals(listOf("10 4100BE3EB811", "18 410080108000"), reply.text())
        assertEquals(listOf(bad), reply.unreadable)
    }

    @Test fun refusesAnyWrongOrLostDigit() {
        for ((protocol, line, _) in good) for (i in line.indices) if (line[i] != ' ') {
            for (digit in "0123456789ABCDEF") if (digit != line[i])
                assertTrue(decode(protocol, line.replaceRange(i, i + 1, "$digit")).messages.isEmpty(), "$protocol $i $digit")
            assertTrue(decode(protocol, line.removeRange(i, i + 1)).messages.isEmpty(), "$protocol $i")
        }
    }

    // Protocol 3 sends no length and only adds the bytes up. The caller must check the length.
    @Test fun iso9141ChecksumCanMissALostZeroByte() {
        assertEquals(listOf("10 41BE3EB811"), decode(Protocol.Iso9141, "48 6B 10 41 BE 3E B8 11 C9").text())
        assertTrue(decode(Protocol.J1850Vpw, "48 6B 10 41 BE 3E B8 11 FA").messages.isEmpty())
        assertTrue(decode(Protocol.KwpFastStart, "86 F1 10 41 BE 3E B8 11 8D").messages.isEmpty())
    }

    @Test fun protocolsAreNotInterchangeable() {
        assertTrue(decode(Protocol.Iso9141, "48 6B 10 41 00 BE 3E B8 11 FA").messages.isEmpty())
        assertTrue(decode(Protocol.J1850Vpw, "48 6B 10 41 00 BE 3E B8 11 C9").messages.isEmpty())
    }

    @Test fun rejectsWrongHeadersEvenWithCorrectChecksums() {
        for ((protocol, line) in listOf(
            Protocol.Iso9141 to "86 F1 10 41 00 BE 3E B8 11 8D",
            Protocol.Iso9141 to "49 6B 10 41 00 BE 3E B8 11 CA",
            Protocol.J1850Pwm to "48 6B 10 41 00 BE 3E B8 11 FA",
            Protocol.J1850Vpw to "41 6B 10 41 05 7B 4A",
            Protocol.KwpSlowStart to "C6 F1 10 41 00 BE 3E B8 11 CD"
        )) assertEquals(listOf(line), decode(protocol, line).unreadable)
    }

    @Test fun acceptsMaximumKwpLengthAndRejectsOneMoreByte() {
        val body = "80 F1 10 FF 41" + " 00".repeat(254)
        val extra = "$body 00 C1"
        val reply = decode(Protocol.KwpFastStart, "$body C1", extra)
        assertEquals(255, reply.messages.single().bytes.size)
        assertEquals(listOf(extra), reply.unreadable)
    }

    @Test fun keepsZeroAndRejectsSplitBytes() {
        val bad = "48 6B 10 41 0D 0 0 11"
        val reply = decode(Protocol.Iso9141, "48 6B 10 41 0D 00 11", bad)
        assertEquals(listOf("10 410D00"), reply.text())
        assertEquals(listOf(bad), reply.unreadable)
    }

    @Test fun preservesOrderAndSourceHintsAfterInputChanges() {
        val bad = "48 6B 10 41 00 0G"
        val wrongSum = "48 6B 11 41 0D 00 11"
        val lines = mutableListOf("48 6B 10 41 0D 00 11", bad, "48 6B 11 41 0D 00 12", wrongSum, "NO DATA")
        val reply = SerialDecoder.decode(Protocol.Iso9141, lines)
        val rejected = CanDecoder.decode(Protocol.Iso9141, lines)
        val original = lines.toList()
        lines.clear()
        assertEquals(original, rejected.unreadable)
        assertEquals(listOf("10", "10", "11", "11", null), reply.parts.map { it.ecu })
        assertEquals(listOf("10 410D00", "11 410D00"), reply.text())
        assertEquals(listOf(bad, wrongSum, "NO DATA"), reply.unreadable)
        assertIs<UnreadableLine>(reply.parts[1])
        assertFailsWith<UnsupportedOperationException> { (reply.parts as MutableList<BusPart>).clear() }
    }

    @Test fun readsALongKwpMessage() {
        val line = "80 F1 10 46 61" + " 07".repeat(69) + " 0B"
        assertEquals(70, decode(Protocol.KwpFastStart, line).messages.single().bytes.size)
    }

    // The checksums are right, so only the layout is wrong: no address, wrong target, wrong length, no data, too long.
    @Test fun refusesWrongLayouts() {
        for ((protocol, line) in listOf(Protocol.KwpFastStart to "06 F1 10 41 00 BE 3E B8 11 0D",
            Protocol.KwpFastStart to "86 33 10 41 00 BE 3E B8 11 CF", Protocol.KwpFastStart to "85 F1 10 41 00 BE 3E B8 11 8C",
            Protocol.KwpFastStart to "80 F1 10 00 41 00 C2", Protocol.J1850Vpw to "48 6B 10 41 00 01 02 03 04 05 06 99 7F"))
            assertEquals(listOf(line), decode(protocol, line).unreadable)
    }

    @Test fun neverGuessesAtOtherText() {
        for (protocol in Protocol.entries) for (line in listOf("NO DATA", "", "41 00 BE 3E B8 11", "48 6B 10 41", "7E8 06 41 00 BE 3F B8 13 00"))
            assertEquals(listOf(line), decode(protocol, line).unreadable, "$protocol")
    }
}

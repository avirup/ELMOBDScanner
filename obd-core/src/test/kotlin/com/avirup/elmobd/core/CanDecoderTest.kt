package com.avirup.elmobd.core

import kotlin.test.*

// Replies marked "data sheet" are printed in the ELM327 data sheet. The others follow the standard.
class CanDecoderTest {
    private fun decode(vararg lines: String, protocol: Protocol = Protocol.Can11Fast) =
        CanDecoder.decode(protocol, lines.toList())
    private fun BusReply.text() = messages.map { m -> m.ecu + " " + m.bytes.joinToString("") { "%02X".format(it) } }

    @Test fun knowsOnlyTheStandardProtocols() {
        assertEquals("123456789", Protocol.entries.joinToString("") { it.code.toString() })
        assertEquals(Protocol.Can11Fast, Protocol.of('6'))
        for (code in "0ABC") assertNull(Protocol.of(code), "$code")
    }

    // Data sheet, with a padding byte that is not part of the message.
    @Test fun readsOneLineAndDropsPadding() {
        val reply = decode("7E8 06 41 00 BE 3F B8 13 00")
        assertEquals(listOf("7E8 4100BE3FB813"), reply.text())
        assertTrue(reply.unreadable.isEmpty())
        assertEquals(listOf("7E8 4100BE3FB813"), decode("7E8064100BE3FB813").text())
    }

    @Test fun readsLongAddresses() {
        val both = listOf("18DAF110 4100BE3FB813", "18DAF118 410080108000")
        for (protocol in listOf(Protocol.Can29Fast, Protocol.Can29Slow)) assertEquals(both,
            decode("18 DA F1 10 06 41 00 BE 3F B8 13 00", "18DAF11806410080108000", protocol = protocol).text())
    }

    // Data sheet: calibration IDs from two ECUs, mixed together.
    @Test fun joinsMixedLongReplies() {
        val reply = decode("7E8 10 13 49 04 01 35 36 30", "7E8 21 32 38 39 34 39 41 43", "7E9 10 13 49 04 01 35 36 30",
            "7E8 22 00 00 00 00 00 00 31", "7E9 21 32 38 39 35 34 41 43", "7E9 22 00 00 00 00 00 00 00")
        assertEquals(listOf("7E8 49040135363032383934394143000000000000",
            "7E9 49040135363032383935344143000000000000"), reply.text())
        assertTrue(reply.unreadable.isEmpty())
    }

    @Test fun lineNumbersStartAgainAfterFifteen() {
        // 6 bytes in the first line and 7 in each of the next 17.
        val lines = listOf("7E8107D010203040506") + (1..17).map { "7E82" + "%X".format(it % 16) + "11223344556677" }
        val reply = decode(*lines.toTypedArray())
        assertEquals(125, reply.messages.single().bytes.size)
        assertTrue(reply.unreadable.isEmpty())
    }

    @Test fun incompleteLongRepliesGiveNoMessage() {
        val first = "7E8 10 13 49 04 01 35 36 30"
        val second = "7E8 21 32 38 39 34 39 41 43"
        val third = "7E8 22 00 00 00 00 00 00 31"
        for (lines in listOf(listOf(first, second), listOf(first, third), listOf(second, third), listOf(first, third, second),
            listOf(first, "7E8 21 32 38 39", third), listOf(first, second, second, third))) {
            val reply = decode(*lines.toTypedArray())
            assertTrue(reply.messages.isEmpty(), "$lines")
            assertEquals(lines, reply.unreadable)
        }
    }

    @Test fun aNewReplyReplacesAnUnfinishedOne() {
        val reply = decode("7E8 10 13 49 04 01 35 36 30", "7E8 03 7F 09 78", "7E8 21 32 38 39 34 39 41 43")
        assertEquals(listOf("7E8 7F0978"), reply.text())
        assertEquals(2, reply.unreadable.size)
    }

    @Test fun oneBadLineDoesNotHideAnotherEcu() {
        val bad = "7E8 06 41 00 BE 3F <DATA ERROR"
        val reply = decode(bad, "7E9 06 41 00 80 10 80 00")
        assertEquals(listOf("7E9 410080108000"), reply.text())
        assertEquals(listOf(bad), reply.unreadable)
    }

    @Test fun neverGuessesAtOddLines() {
        for (line in listOf("NO DATA", "7E8", "7E8 06 41 00 BE", "7E8 00 41 00", "7E8 08 41 00 BE 3F B8 13 00", "7E8 06 41 00 BE 3F B8 1",
            "7E8 30 00 00", "7E8 8 06 41 00 BE 3F B8 13 00", "41 00 BE 3F B8 13", "0: 49 04 01 35 36 30", "013")) {
            val reply = decode(line)
            assertTrue(reply.messages.isEmpty(), line)
            assertEquals(listOf(line), reply.unreadable)
        }
        assertTrue(decode("41 00 BE 3F B8 13", protocol = Protocol.Can29Fast).messages.isEmpty())
    }

    @Test fun leavesOlderProtocolsAlone() {
        val line = "48 6B 10 41 00 BE 3E B8 11 FA"
        val reply = decode(line, protocol = Protocol.J1850Vpw)
        assertTrue(reply.messages.isEmpty())
        assertEquals(listOf(line), reply.unreadable)
    }
}

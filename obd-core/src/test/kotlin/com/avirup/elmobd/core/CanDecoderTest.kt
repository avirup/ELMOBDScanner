package com.avirup.elmobd.core

import kotlin.test.*

internal val BusReply.messages get() = parts.filterIsInstance<EcuMessage>()
internal val BusReply.unreadable get() = parts.filterIsInstance<UnreadableLine>().map { it.text }
internal fun BusReply.text() = messages.map { m -> m.ecu + " " + m.bytes.joinToString("") { "%02X".format(it) } }

// Replies marked "data sheet" are printed in the ELM327 data sheet. The others follow the standard.
class CanDecoderTest {
    private fun decode(vararg lines: String, protocol: Protocol = Protocol.Can11Fast) =
        CanDecoder.decode(protocol, lines.toList())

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

    @Test fun damagedFrameEndsOnlyItsOwnLongReply() {
        val first = "7E8 10 08 49 04 01 11 22 33"
        val last = "7E8 21 44 55"
        for (bad in listOf("7e8 21 4 4 55", "7E82144F", "7E8 21 44 <DATA ERROR", "7E8")) {
            val reply = decode(first, "7E9 10 08 49 04 01 AA BB CC", bad, last, "7E9 21 DD EE")
            assertEquals(listOf("7E9 490401AABBCCDDEE"), reply.text())
            assertEquals(listOf(first, bad, last), reply.unreadable)
            assertSame(reply.messages.single(), reply.parts.last())
            assertEquals(listOf("7E8", "7E8", "7E8", "7E9"), reply.parts.map { it.ecu })
        }
    }

    @Test fun joinsLongAddressesAndDropsFinalPadding() {
        val reply = decode("18 da f1 10 10 08 49 04 01 aa bb cc", "18DAF11021DDEE0000000000",
            protocol = Protocol.Can29Slow)
        assertEquals(listOf("18DAF110 490401AABBCCDDEE"), reply.text())
        assertTrue(reply.unreadable.isEmpty())
    }

    @Test fun acceptsOnlyWholeBytesAndValidAddresses() {
        for ((protocol, address) in listOf(Protocol.Can11Slow to "7ff", Protocol.Can29Fast to "1fffffff")) {
            val tooHigh = if (protocol == Protocol.Can11Slow) "800" else "20000000"
            val bad = listOf("$tooHigh 03 41 0D 12", "$address 03 41 0D 1 2", "$address 0 3 41 0D 12",
                "$address 03 41 0D 12 00 00 00 00 00")
            val reply = decode(*bad.toTypedArray(), "$address  03 41 0d 12", protocol = protocol)
            assertEquals(listOf("${address.uppercase()} 410D12"), reply.text())
            assertEquals(bad, reply.unreadable)
        }
    }

    @Test fun emptyInputGivesNoMessagesOrErrors() {
        val reply = decode()
        assertTrue(reply.messages.isEmpty())
        assertTrue(reply.unreadable.isEmpty())
    }

    @Test fun messageKeepsItsOwnBytes() {
        val source = mutableListOf(0x41, 0x0D, 0)
        val message = EcuMessage("7E8", source)
        source.clear()
        assertEquals(listOf(0x41, 0x0D, 0), message.bytes)
        assertFailsWith<UnsupportedOperationException> { (message.bytes as MutableList<Int>).clear() }
    }

    @Test fun leavesOlderProtocolsAlone() {
        val line = "48 6B 10 41 00 BE 3E B8 11 FA"
        val reply = decode(line, protocol = Protocol.J1850Vpw)
        assertTrue(reply.messages.isEmpty())
        assertEquals(listOf(line), reply.unreadable)
    }
}

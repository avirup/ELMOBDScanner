package com.avirup.elmobd.core

import kotlin.test.*

class DiagnosticDecoderTest {
    private val stored = DiagnosticCommands.faultCodes(FaultKind.Stored)

    private fun ask(command: ReadCommand<*>, protocol: Protocol, vararg lines: String) =
        command.answers(protocol.decode(lines.toList())).associateBy { it.ecu }
    private fun data(answer: EcuAnswer<Map<Int, List<Int>>>?) = assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answer)
    private fun codes(answer: EcuAnswer<Map<Int, List<Int>>>?) = FaultCode.list(data(answer).value.values.single())

    // One line of an older car: three header bytes, the data and a checksum.
    private fun serial(ecu: Int, vararg data: Int): String {
        val body = listOf(0x48, 0x6B, ecu) + data.toList()
        return (body + (body.sum() and 0xFF)).joinToString("") { "%02X".format(it) }
    }

    @Test fun requestsOnlyRead() {
        assertEquals(listOf("03", "07", "0A"), FaultKind.entries.map { DiagnosticCommands.faultCodes(it).wire })
        assertEquals(listOf("020200", "020000", "020C00"),
            listOf(DiagnosticCommands.freezeCause, DiagnosticCommands.freezePage(0), DiagnosticCommands.freezeReading(0x0C)).map { it.wire })
        assertEquals(listOf("0620", "0621"), listOf(DiagnosticCommands.monitorPage(0x20), DiagnosticCommands.monitor(0x21)).map { it.wire })
        assertTrue(stored.asksCar)
        assertFalse(AdapterCommands.voltage.asksCar)
    }

    @Test fun codesOnCanAreCountedAndZeroIsAnAnswer() {
        val answers = ask(stored, Protocol.Can11Fast, "7E806430203010171", "7E9024300")
        assertEquals(listOf("P0301", "P0171"), codes(answers["7E8"]))
        assertEquals(emptyList(), codes(answers["7E9"]))
        assertTrue(answers.values.all { data(it).complete })
        // Longer lists arrive in several frames.
        assertEquals(listOf("P0301", "P0171", "P0420"), codes(ask(stored, Protocol.Can11Fast, "7E81008430303010171", "7E8210420")["7E8"]))
        // A real code is kept when it is repeated or followed by zeros. Zeros alone never mean "none".
        for (line in listOf("7E806430203010301", "7E806430203010000"))
            assertEquals(listOf("P0301"), codes(ask(stored, Protocol.Can11Fast, line)["7E8"]))
        assertIs<EcuAnswer.Damaged>(ask(stored, Protocol.Can11Fast, "7E80443010000")["7E8"])
        // The count says two, but only one came.
        assertIs<EcuAnswer.Damaged>(ask(stored, Protocol.Can11Fast, "7E80443020301")["7E8"])
    }

    @Test fun olderCarsSendSeveralLines() {
        val both = ask(stored, Protocol.Iso9141, serial(0x10, 0x43, 3, 1, 1, 0x71, 4, 0x20), serial(0x10, 0x43, 5, 0, 0, 0, 0, 0))
        assertEquals(listOf("P0301", "P0171", "P0420", "P0500"), codes(both["10"]))
        assertTrue(data(both["10"]).complete)
    }

    @Test fun oneDamagedLineOfAnOlderCarMakesEveryListIncomplete() {
        val answers = ask(stored, Protocol.Iso9141, serial(0x10, 0x43, 0, 0, 0, 0, 0, 0), serial(0x18, 0x43, 0, 0, 0, 0, 0, 0), "486B1043030101")
        assertEquals(setOf("10", "18"), answers.keys)
        assertTrue(answers.values.none { data(it).complete })
    }

    @Test fun onCanDamageStaysWithItsEcu() {
        val answers = ask(stored, Protocol.Can11Fast, "7E81008430303010171", "7E9024300")
        assertIs<EcuAnswer.Damaged>(answers["7E8"])
        assertTrue(data(answers["7E9"]).complete)
    }

    @Test fun aListGoesOnAfterAPrompt() {
        fun reply(line: String) = Protocol.Iso9141.decode(listOf(line))
        val first = reply(serial(0x10, 0x43, 3, 1, 0, 0, 0, 0))
        val second = reply(serial(0x10, 0x43, 1, 0x71, 0, 0, 0, 0))
        assertEquals(listOf("P0301", "P0171"), codes(stored.wholeList(Protocol.Iso9141, listOf(first, second))?.single()))
        val damaged = stored.wholeList(Protocol.Iso9141, listOf(reply("486B10430301"), second))?.single { it is EcuAnswer.Data }
        assertFalse(data(damaged).complete)
        assertNull(ObdCommands.vin.wholeList(Protocol.Iso9141, listOf(first)))
    }

    @Test fun aRefusalIsNotAList() {
        val answers = ask(DiagnosticCommands.faultCodes(FaultKind.Permanent), Protocol.Can11Fast, "7E8037F0A11", "7E9037F0A22", "7EA037F0A78")
        assertTrue(assertIs<EcuAnswer.Refused>(answers["7E8"]).permanent)
        assertFalse(assertIs<EcuAnswer.Refused>(answers["7E9"]).permanent)
        assertIs<EcuAnswer.Waiting>(answers["7EA"])
        assertIs<EcuAnswer.Mismatch>(ask(stored, Protocol.Can11Fast, "7E8024700")["7E8"])
    }

    @Test fun freezeFrameNeedsTheAskedReadingOfTheFirstFrame() {
        val rpm = DiagnosticCommands.freezeReading(0x0C)
        assertEquals(mapOf(0x0C to listOf(0x1A, 0xF8)), data(ask(rpm, Protocol.Can11Fast, "7E805420C001AF8")["7E8"]).value)
        assertIs<EcuAnswer.Damaged>(ask(rpm, Protocol.Can11Fast, "7E805420C011AF8")["7E8"])
        assertIs<EcuAnswer.Damaged>(ask(rpm, Protocol.Can11Fast, "7E804420C001A")["7E8"])
        assertIs<EcuAnswer.Mismatch>(ask(rpm, Protocol.Can11Fast, "7E805420D001AF8")["7E8"])
        assertEquals(listOf("P0301"), codes(ask(DiagnosticCommands.freezeCause, Protocol.Can11Fast, "7E8054202000301")["7E8"]))
    }

    @Test fun testResultsNeedWholeRecords() {
        val catalyst = DiagnosticCommands.monitor(0x21)
        val good = ask(catalyst, Protocol.Can11Fast, "7E8100A462101200010", "7E82100000020")["7E8"]
        assertEquals(listOf(0x21, 1, 0x20, 0, 0x10, 0, 0, 0, 0x20), data(good).value.getValue(0x21))
        assertIs<EcuAnswer.Damaged>(ask(catalyst, Protocol.Can11Fast, "7E805462101200010")["7E8"])
        assertEquals(listOf(0x80, 0, 0, 1), data(ask(DiagnosticCommands.monitorPage(0), Protocol.Can11Fast, "7E806460080000001")["7E8"]).value.getValue(0))
    }
}

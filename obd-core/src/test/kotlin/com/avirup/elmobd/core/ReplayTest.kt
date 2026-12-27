package com.avirup.elmobd.core

import kotlin.test.*

// The whole way from adapter text to evidence. The answers in this file came from the owner's car in December 2026
// and are written down in the notes of the old app. Those notes hold no addresses, lengths or checksums, so
// everything around an answer is rebuilt from the standards. Only AdapterReportTest reads untouched replies.
class ReplayTest {
    private val ecu = "7E8"
    private val car = VehicleScope()
    private val standard = MeasurementCatalogue.standard

    private fun lines(command: String, text: String): ElmReply = ElmDecoder.decode(command, text)
    private fun ask(command: String, text: String, vararg pids: Int, protocol: Protocol = Protocol.Can11Fast) =
        ObdDecoder.readings(protocol.decode(lines(command, text).lines), pids.associateWith {
            if (SupportBitmap.isPage(it)) SupportBitmap.WIDTH else standard.widths(listOf(it)).getValue(it)
        })
    private fun data(answers: List<EcuAnswer<Map<Int, List<Int>>>>) =
        assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answers.single()).value
    private fun value(id: String, pid: Int, text: String) =
        standard.values(pid, data(ask("01%02X".format(pid), text, pid)).getValue(pid)).getValue(id)

    private val pages = listOf(
        0x00 to "7E8 06 41 00 BC 3E B0 13", 0x20 to "7E8 06 41 20 80 05 A0 01", 0x40 to "7E8 06 41 40 68 00 00 00"
    ).map { (page, text) -> SupportBitmap(page, data(ask("01%02X".format(page), text, page)).getValue(page)) }

    // The old app asked for every PID up to 64. Exactly these answered, so the list does not depend on the bitmaps.
    private val answered = setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11, 0x13, 0x14, 0x1C, 0x1F,
        0x21, 0x2E, 0x30, 0x31, 0x33, 0x42, 0x43, 0x45)

    @Test fun theListsOfTheRealCarMatchWhatItAnswered() {
        assertEquals(answered, pages.flatMap { it.pids }.toSet())
        assertEquals(listOf(0x20, 0x40, null), pages.map { it.nextPage })
        assertTrue(standard.pids.containsAll(answered))
    }

    @Test fun readsTheFixedAnswersOfTheRealCar() {
        assertEquals(MeasuredValue.Code(4, "OBD I"), value("emissions.compliance", 0x1C, "7E8 03 41 1C 04"))
        assertEquals(listOf("Bank 1 sensor 1"),
            assertIs<MeasuredValue.Flags>(value("emissions.oxygenSensors", 0x13, "7E8 03 41 13 01")).set)
        assertEquals(MeasuredValue.Number(0.0), value("emissions.purge", 0x2E, "7E8 03 41 2E 00"))
    }

    // Warm idle while parked. Three readings need two CAN lines.
    @Test fun readsAGroupAtIdle() {
        val pids = intArrayOf(0x0C, 0x0D, 0x0B)
        val found = data(ask("010C0D0B", "7E8 10 08 41 0C 0D 84 0D 00\r7E8 21 0B 1F 00 00 00 00 00\r\r", *pids))
        assertEquals(listOf(865.0, 0.0, 31.0),
            pids.map { (standard.values(it, found.getValue(it)).values.single() as MeasuredValue.Number).value })
    }

    // The real car stays silent when it lacks a reading. Only its list says "unsupported".
    @Test fun silenceDoesNotChangeWhatTheListSays() {
        val reply = lines("0110", "NO DATA\r\r")
        assertEquals(AdapterError.NoData, reply.error)
        val origin = Origin(Fact.Support(car, ecu, 0x10), Source.Connection, 1)
        val silent = Evidence.of<Boolean>(null, origin)
        assertIs<Evidence.NotAnswered>(silent)
        assertIs<Evidence.Unsupported>(silent.over(Evidence.support(pages[0], origin)))
    }

    // The same two answers in the layout of every protocol, with the progress text that comes before the first one.
    private val layouts = listOf(
        Triple('1', "41 6B 10 41 00 BC 3E B0 13 D7", "41 6B 10 41 0C 0D 84 B5"),
        Triple('2', "48 6B 10 41 00 BC 3E B0 13 BD", "48 6B 10 41 0C 0D 84 3A"),
        Triple('3', "48 6B 10 41 00 BC 3E B0 13 C1", "48 6B 10 41 0C 0D 84 A1"),
        Triple('4', "86 F1 10 41 00 BC 3E B0 13 85", "84 F1 10 41 0C 0D 84 63"),
        Triple('5', "80 F1 10 06 41 00 BC 3E B0 13 85", "80 F1 10 04 41 0C 0D 84 63"),
        Triple('6', "7E8 06 41 00 BC 3E B0 13", "7E8 04 41 0C 0D 84"),
        Triple('7', "18 DA F1 10 06 41 00 BC 3E B0 13", "18 DA F1 10 04 41 0C 0D 84"),
        Triple('8', "7E8 06 41 00 BC 3E B0 13 00", "7E8 04 41 0C 0D 84 00 00 00"),
        Triple('9', "18 DA F1 10 06 41 00 BC 3E B0 13 00", "18 DA F1 10 04 41 0C 0D 84 00 00 00"))

    @Test fun everyProtocolGivesTheSameResult() {
        assertEquals(Protocol.entries.map { it.code }, layouts.map { it.first })
        for ((code, list, speed) in layouts) for (spaces in listOf(true, false)) {
            fun sent(text: String) = if (spaces) text else text.replace(" ", "")
            val progress = if (code in '3'..'5') "SEARCHING...\rBUS INIT: ...OK\r" else "SEARCHING...\r"
            val first = "0100\r$progress${sent(list)}\r\r"
            // The protocol is known only after the first answer.
            val protocol = assertNotNull(Protocol.of(assertNotNull(ElmDecoder.protocolCode(lines("ATDPN", "A$code\r\r")))))
            assertTrue(protocol.decode(lines("0100", first).lines).unreadable.isEmpty(), "$protocol")
            val page = SupportBitmap(0, data(ask("0100", first, 0, protocol = protocol)).getValue(0))
            assertEquals(pages[0].pids, page.pids, "$protocol")

            val answer = ask("010C", "010C\r${sent(speed)}\r\r", 0x0C, protocol = protocol).single()
            val bytes = assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answer).value.getValue(0x0C)
            assertEquals(MeasuredValue.Number(865.0), standard.values(0x0C, bytes)["engine.rpm"], "$protocol")
            val support = Evidence.support(page, Origin(Fact.Support(car, answer.ecu, 0x0C), Source.Connection, 1))
            assertTrue(assertIs<Evidence.Known<Boolean>>(support).value)
        }
    }
}

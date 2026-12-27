package com.avirup.elmobd.core

import kotlin.test.*

class ElmDecoderTest {
    private fun decode(raw: String, wire: String = "0100") = ElmDecoder.decode(wire, raw)

    @Test fun removesEchoAndProgress() {
        val reply = decode("0100\rSEARCHING...\r7E8 06 41 00 BE 3E B8 13 \r\r")
        assertEquals(listOf("7E8 06 41 00 BE 3E B8 13"), reply.lines)
        assertTrue(reply.echoed && reply.searched)
        assertNull(reply.error)
    }

    @Test fun findsDataOnTheProgressLine() =
        assertEquals(listOf("7E8064100BE3EB813"), decode("SEARCHING...7E8064100BE3EB813\r").lines)

    @Test fun recognisesEveryAdapterError() {
        val cases = mapOf("?" to AdapterError.UnknownCommand, "NO DATA" to AdapterError.NoData,
            "SEARCHING...\rUNABLE TO CONNECT" to AdapterError.UnableToConnect, "SEARCHING...\rSTOPPED" to AdapterError.Stopped,
            "BUS INIT: ...ERROR" to AdapterError.BusInit, "BUFFER FULL" to AdapterError.BufferFull,
            "CAN ERROR" to AdapterError.CanError, "ERR94" to AdapterError.Other, "LV RESET" to AdapterError.LowVoltageReset)
        for ((raw, error) in cases) assertEquals(error, decode("$raw\r\r").error, raw)
    }

    @Test fun keepsDamagedData() {
        val reply = decode("7E8064100BE3E <DATA ERROR\r")
        assertEquals(AdapterError.DataError, reply.error)
        assertEquals(1, reply.lines.size)
    }

    @Test fun successfulBusInitIsNotData() {
        val reply = decode("BUS INIT: ...OK\r8610F14100BE3EB81131\r")
        assertNull(reply.error)
        assertEquals(1, reply.lines.size)
    }

    @Test fun readsIdentity() {
        assertEquals(Firmware("ELM327 v1.5", "1.5"), ElmDecoder.firmware(decode("ATZ\r\r\rELM327 v1.5\r\r", "ATZ")))
        // A cut first byte or noise before the banner must not change the identity.
        assertEquals(Firmware("ELM327 v2.1", "2.1"), ElmDecoder.firmware(decode("\u0000\u00FCELM327 v2.1\r", "ATZ")))
        assertEquals(Firmware("vLinker MC", null), ElmDecoder.firmware(decode("vLinker MC\r", "ATI")))
        for (raw in listOf("", "?", "OK", "NO DATA")) assertNull(ElmDecoder.firmware(decode(raw, "ATI")), raw)
    }

    @Test fun readsStatus() {
        assertEquals(12.4, ElmDecoder.voltage(decode("12.4V\r", "ATRV")))
        assertNull(ElmDecoder.voltage(decode("?\r", "ATRV")))
        assertEquals('6', ElmDecoder.protocolCode(decode("A6\r", "ATDPN")))
        assertNull(ElmDecoder.protocolCode(decode("A0\r", "ATDPN")))
    }

    @Test fun onlyReadCommandsCanExist() {
        // Clear codes, write, actuator, security, saved adapter settings, second command in one line.
        for (wire in listOf("04", "2E1234", "3101", "2701", "ATPP0CSV23", "ATSP6", "ATM1", "AT@3X", "0100\r04", "", "atz"))
            assertFailsWith<IllegalArgumentException>(wire) { Command(wire, AdapterCommands.identify.timeout) { it } }
        assertFailsWith<IllegalArgumentException> { AdapterCommands.protocolHint('0') }
        assertEquals(listOf("0100", "0120", "01E0"), listOf(0, 0x20, 0xE0).map { ObdCommands.supportPage(it).wire })
        for (page in listOf(-32, 0x0C, 0x100)) assertFailsWith<IllegalArgumentException> { ObdCommands.supportPage(page) }
    }

    @Test fun tellsBothSleepWarningsApart() {
        for (text in listOf("LP ALERT", "\r!lp alert\r", "0100\r7E8064100BE3EB813\rLP ALERT")) assertTrue(ElmDecoder.fallsAsleep(text), text)
        for (text in listOf("", "ACT ALERT\r", "HELP ALERT", "LP ALER")) assertFalse(ElmDecoder.fallsAsleep(text), text)
        for (text in listOf("", "\u0000\r", "ACT ALERT\r\r", "!LP ALERT")) assertTrue(ElmDecoder.saysNothing(text), text)
        assertFalse(ElmDecoder.saysNothing("ACT ALERT\rOK"))
        assertEquals(listOf("7E8064100BE3EB813"), decode("ACT ALERT\r0100\r7E8064100BE3EB813\r").lines)
    }
}

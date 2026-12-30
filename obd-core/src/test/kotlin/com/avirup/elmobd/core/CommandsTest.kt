package com.avirup.elmobd.core

import kotlin.test.*

class CommandsTest {

    @Test fun onlyTheSelectedCanEngineCanSupplyPrivateIdentifiers() {
        val bus = Protocol.Can11Fast
        val command = ObdCommands.engineSerial(bus, "7E8")
        assertTrue(command.isIdentity)
        assertEquals("22F18C", command.wire)
        assertEquals("22F190", ObdCommands.engineVin(Protocol.Can29Fast, "18DAF110").wire)
        refused { ObdCommands.engineSerial(Protocol.KwpFastStart, "10") }
        refused { ObdCommands.engineVin(bus, "7DF") }
        refused { ManufacturerReads.parse(command.wire) }
        assertTrue(command.answers(bus.decode(listOf("7E90762F18C31323334"))).isEmpty())
        assertIs<EcuAnswer.Damaged>(command.answers(bus.decode(listOf("7E80762F18C31323334"))).single())
        assertIs<EcuAnswer.Mismatch>(command.answers(bus.decode(listOf("7E80762F19031323334"))).single())
        for (bad in listOf("00000000", "123456789", "UNKNOWN", "ABC", "X".repeat(65), "TESTCAR0000000001"))
            assertFalse(VehicleIdentity.isSerial(bad))
    }

    private fun refused(block: () -> Unit) = assertFailsWith<IllegalArgumentException> { block() }

    @Test fun readingsAreGroupedUpToThreeAndShared() {
        val group = ObdCommands.readings(listOf(0x0D, 0x0C, 5))
        assertEquals("01050C0D", group.wire)
        assertTrue(group.sharesReply(ObdCommands.readings(listOf(5, 0x0C, 0x0D))))
        refused { ObdCommands.readings(listOf(5, 5)) }
        refused { ObdCommands.readings(emptyList()) }
        refused { ObdCommands.readings((4..7).toList()) }
        refused { ObdCommands.readings(listOf(0x20)) }
    }

    @Test fun onlyHarmlessManufacturerRequestsExist() {
        assertEquals("2101", ObdCommands.manufacturer(Protocol.Can11Fast, "7E8", RequestItem(0x21, 1), 38).wire)
        assertEquals("22000A", ObdCommands.manufacturer(Protocol.Can29Fast, "18DAF110", RequestItem(0x22, 0x0A), 1).wire)
        for (item in listOf(RequestItem(0x04, 0), RequestItem(0x10, 3), RequestItem(0x27, 1), RequestItem(0x2E, 1), RequestItem(0x31, 1),
            RequestItem(0x21, 0x81), RequestItem(0x22, 0xF190))) refused { ObdCommands.manufacturer(Protocol.Can11Fast, "7E8", item, 4) }
        for (ecu in listOf("7E0", "7DF", "10", "18DAF1F1", "760")) refused { ObdCommands.manufacturer(Protocol.Can11Fast, ecu, RequestItem(0x21, 1), 4) }
        // Even inside this module, nothing else can be made.
        for (wire in listOf("04", "0400", "08", "0801", "0304", "02", "0202", "020201", "06", "060100", "2E0102", "ATSH760", "ATSHDAF1F1", "22F18B", "22F191", "0100000000", "ATSP6", "ATSH7E8"))
            refused { Command(wire, ObdCommands.firstSupportPage.timeout) { } }
    }

    @Test fun anAddressIsWorkedOutFromTheReply() {
        assertEquals("ATSH7E7", AdapterCommands.askOnly("7EF").wire)
        assertEquals("ATSHDA10F1", AdapterCommands.askOnly("18DAF110").wire)
        assertEquals("ATSH7DF", AdapterCommands.askEveryone("7EF").wire)
        assertEquals("ATSHDB33F1", AdapterCommands.askEveryone("18DAF110").wire)
    }

    @Test fun impossibleLengthsAreRejectedBeforeQueuing() {
        for ((service, max) in listOf(0x21 to 4093, 0x22 to 4092)) {
            val request = RequestItem(service, 1)
            ObdCommands.manufacturer(Protocol.Can11Fast, "7E8", request, max)
            for (length in listOf(0, -1, max + 1)) refused {
                ObdCommands.manufacturer(Protocol.Can11Fast, "7E8", request, length)
            }
        }
        refused { ObdCommands.readings(listOf(0xFF)) }
        assertEquals(mapOf(12 to 2), ObdCommands.readings(listOf(12)).widths)
    }

    @Test fun onlyTheListedVehicleInformationCanBeAsked() {
        assertEquals(listOf("0902", "0904", "0906", "090A"),
            listOf(ObdCommands.vin, ObdCommands.calibration, ObdCommands.verification, ObdCommands.ecuName).map { it.wire })
        for (wire in listOf("0900", "0901", "0908", "09", "090204"))
            refused { Command(wire, ObdCommands.firstSupportPage.timeout) { } }
        assertFalse(ObdCommands.firstSupportPage.isIdentity)
    }

    @Test fun identityRepliesAreReadOnEveryKindOfBus() {
        val vin = "TESTCAR0000000001"
        fun read(command: ReadCommand<*>, protocol: Protocol, vararg lines: String) =
            command.answers(protocol.decode(lines.toList())).associate { it.ecu to (it as? EcuAnswer.Data)?.value?.values?.single() }
        fun codes(text: String) = text.map { it.code }
        fun hex(bytes: List<Int>) = bytes.joinToString("") { "%02X".format(it) }

        val long = hex(listOf(0x49, 2, 1) + codes(vin))
        assertEquals(mapOf("7E8" to codes(vin), "7E9" to null), read(ObdCommands.vin, Protocol.Can11Fast,
            "7E81014" + long.take(12), "7E9037F0912", "7E821" + long.substring(12, 26), "7E822" + long.drop(26)))

        // Older cars send numbered parts and fill the first one with zeros.
        val parts = (listOf(0, 0, 0) + codes(vin)).chunked(4).mapIndexed { i, part ->
            val body = listOf(0x48, 0x6B, 0x10, 0x49, 2, i + 1) + part
            hex(body + (body.sum() and 0xFF))
        }
        assertEquals(mapOf("10" to codes(vin)), read(ObdCommands.vin, Protocol.Iso9141, *parts.toTypedArray()))
        assertEquals(mapOf<String, List<Int>?>("10" to null), read(ObdCommands.vin, Protocol.Iso9141, *parts.drop(1).toTypedArray()))

        val two = codes("EXAMPLE-001".padEnd(16, '\u0000') + "EXAMPLE-002".padEnd(16, '\u0000'))
        val reply = hex(listOf(0x49, 4, 2) + two)
        val frames = listOf("7E81023" + reply.take(12)) + reply.drop(12).chunked(14).mapIndexed { i, part -> "7E8%02X%s".format(0x21 + i, part) }
        assertEquals(mapOf("7E8" to two), read(ObdCommands.calibration, Protocol.Can11Fast, *frames.toTypedArray()))
    }

    @Test fun aBlockOfUnknownLengthIsReadAsItComes() {
        val protocol = Protocol.Can11Fast
        val read = ObdCommands.unknown(protocol, "7E8", RequestItem(0x21, 1))
        assertEquals("2101", read.wire)
        fun data(vararg lines: String) = read.answers(protocol.decode(lines.toList())).filterIsInstance<EcuAnswer.Data<Map<Int, List<Int>>>>()
            .associate { it.ecu to it.value.getValue(1) }
        assertEquals(mapOf("7E8" to listOf(0x11, 0x22)), data("7E80461011122"))
        // Another ECU was not asked, and an empty block is still an answer.
        assertEquals(mapOf("7E8" to emptyList()), data("7E8026101", "7E90461011122"))
        assertEquals(mapOf("7E8" to (1..9).toList()), data("7E8100B610101020304", "7E82105060708090000"))
        assertEquals(0x31, read.answers(protocol.decode(listOf("7E8037F2131"))).filterIsInstance<EcuAnswer.Refused>().single().code)
        // Only what a vehicle file may list too.
        for (item in listOf(RequestItem(0x21, 0x80), RequestItem(0x22, 0xF190), RequestItem(0x2E, 1), RequestItem(0x27, 1)))
            assertFails { ObdCommands.unknown(protocol, "7E8", item) }
        assertFails { ObdCommands.unknown(Protocol.Iso9141, "10", RequestItem(0x21, 1)) }
        assertFails { ObdCommands.unknown(protocol, "7DF", RequestItem(0x21, 1)) }
        assertTrue(ManufacturerReads.permits(RequestItem(0x22, 0xF40C)))
        assertFalse(ManufacturerReads.permits(RequestItem(0x22, 0xF190)))
    }
}

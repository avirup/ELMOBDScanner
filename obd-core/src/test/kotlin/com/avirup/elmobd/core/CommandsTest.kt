package com.avirup.elmobd.core

import kotlin.test.*

class CommandsTest {
    private fun refused(block: () -> Unit) = assertFailsWith<IllegalArgumentException> { block() }

    @Test fun readingsAreGroupedUpToThreeAndShared() {
        val group = ObdCommands.readings(mapOf(0x0D to 1, 0x0C to 2, 5 to 1))
        assertEquals("01050C0D", group.wire)
        assertSame(group, ObdCommands.readings(linkedMapOf(5 to 1, 0x0C to 2, 0x0D to 1)))
        assertNotSame(ObdCommands.readings(mapOf(5 to 1)), ObdCommands.readings(mapOf(5 to 2)))
        refused { ObdCommands.readings(emptyMap()) }
        refused { ObdCommands.readings((4..7).associateWith { 1 }) }
        refused { ObdCommands.readings(mapOf(0x20 to 4)) }
    }

    @Test fun onlyHarmlessManufacturerRequestsExist() {
        assertEquals("2101", ObdCommands.manufacturer("7E8", RequestItem(0x21, 1), 38).wire)
        assertEquals("22000A", ObdCommands.manufacturer("18DAF110", RequestItem(0x22, 0x0A), 1).wire)
        for (item in listOf(RequestItem(0x04, 0), RequestItem(0x10, 3), RequestItem(0x27, 1), RequestItem(0x2E, 1), RequestItem(0x31, 1),
            RequestItem(0x21, 0x81), RequestItem(0x22, 0xF190))) refused { ObdCommands.manufacturer("7E8", item, 4) }
        for (ecu in listOf("7E0", "7DF", "10", "18DAF1F1", "760")) refused { ObdCommands.manufacturer(ecu, RequestItem(0x21, 1), 4) }
        // Even inside this module, nothing else can be made.
        for (wire in listOf("04", "2E0102", "ATSH760", "ATSHDAF1F1", "22F190", "0100000000", "ATSP6", "ATSH7E8"))
            refused { Command(wire, ObdCommands.firstSupportPage.timeout) { } }
    }

    @Test fun anAddressIsWorkedOutFromTheReply() {
        assertEquals("ATSH7E7", AdapterCommands.askOnly("7EF").wire)
        assertEquals("ATSHDA10F1", AdapterCommands.askOnly("18DAF110").wire)
        assertEquals("ATSH7DF", AdapterCommands.askEveryone("7EF").wire)
        assertEquals("ATSHDB33F1", AdapterCommands.askEveryone("18DAF110").wire)
    }
}

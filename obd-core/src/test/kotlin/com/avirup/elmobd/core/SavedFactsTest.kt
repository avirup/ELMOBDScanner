package com.avirup.elmobd.core

import kotlin.test.*

class SavedFactsTest {
    // Invented.
    private val vin = "TESTCAR0000000001"
    private val car = VehicleScope()
    private val bus = Protocol.Can11Fast
    private val firmware = Firmware("ELM327 v1.5", "1.5")
    private val adapter = AdapterScope("A")
    private val more = listOf(0x18, 0x18, 0, 1)
    private val last = listOf(0, 2, 0, 0)

    private fun DiscoveryResult.page(ecu: String, page: Int, bytes: List<Int>, at: Long = 5, on: Protocol = bus) =
        with(on, page, listOf(EcuAnswer.Data(ecu, mapOf(page to bytes), RequestItem.standard(page))), at, firmware, adapter)
    private fun DiscoveryResult.says(command: ReadCommand<*>, ecu: String, text: String) =
        with(command, listOf(EcuAnswer.Data(ecu, mapOf(command.widths.keys.single() to text.map { it.code }), null)), 6, firmware, adapter)
    private fun complete() = DiscoveryResult(car).page("7E8", 0, more).page("7E8", 0x20, last)
        .says(ObdCommands.vin, "7E8", vin).says(ObdCommands.calibration, "7E8", "EXAMPLE-001")
    private fun source(result: DiscoveryResult, page: Int) = result.page("7E8", page).origin?.source

    @Test fun factsSurviveStorageWithTheirOrigin() {
        val facts = complete().saved()
        assertEquals(Seen(bus, 5, firmware, adapter), facts.protocol)
        assertEquals(Seen(more, 5, firmware, adapter), facts.ecus.getValue("7E8").pages[0])
        assertEquals(Seen(vin, 6, firmware, adapter), facts.ecus.getValue("7E8").vin)
        val scope = VehicleScope()
        val back = facts.restored(scope)
        assertEquals(facts, back.saved())
        assertSame(scope, back.page("7E8", 0x20).origin?.fact?.vehicle)
        assertEquals(Source.LocalCopy, source(back, 0x20))
        // Nothing has answered on this connection yet.
        assertEquals(emptySet(), back.ecus)
        assertEquals(emptyList(), back.unresolved)
        assertFalse(back.identity.complete)
    }

    @Test fun failuresAreNotSaved() {
        val refused = DiscoveryResult(car).page("7E8", 0, more)
            .with(bus, 0x20, listOf(EcuAnswer.Refused("7E8", 0x12, 1, 0x20)), 5, null)
            .with(ObdCommands.vin, listOf(EcuAnswer.Damaged("7E9")), 5, null)
        assertEquals(setOf("7E8"), refused.saved().ecus.keys)
        assertEquals(setOf(0), refused.saved().ecus.getValue("7E8").pages.keys)
        assertEquals(SavedFacts(), DiscoveryResult(car).saved())
    }

    @Test fun savedPagesFillInForAKnownCar() {
        val saved = complete().saved().restored(car)
        val now = DiscoveryResult(car).page("7E8", 0, more, at = 9)
        assertEquals(listOf(0x20), now.unresolved)
        val joined = now.joined(saved)
        assertEquals(emptyList(), joined.unresolved)
        assertEquals(Source.Connection, source(joined, 0))
        assertEquals(Source.LocalCopy, source(joined, 0x20))
        assertEquals(setOf("7E8"), joined.ecus)
        assertEquals(joined.saved(), joined.joined(saved).saved())
        // A newer answer wins.
        assertEquals(Source.Connection, source(joined.page("7E8", 0x20, more), 0x20))
    }

    @Test fun aChangedFirstPageDropsTheOthers() {
        val saved = complete().saved().restored(car)
        val changed = DiscoveryResult(car).page("7E8", 0, listOf(0x18, 0x10, 0, 1)).joined(saved)
        assertEquals(listOf(0x20), changed.unresolved)
        val shorter = DiscoveryResult(car).page("7E8", 0, listOf(0x18, 0x18, 0, 0)).joined(saved)
        assertEquals(emptyList(), shorter.unresolved)
        assertSame(Evidence.NotAsked, shorter.page("7E8", 0x20))
    }

    // The order of the two reads must not matter.
    @Test fun newSoftwareDropsTheOtherPages() {
        val saved = complete().saved().restored(car)
        val first = DiscoveryResult(car).page("7E8", 0, more)
        val after = first.joined(saved).says(ObdCommands.calibration, "7E8", "EXAMPLE-002")
        val before = first.says(ObdCommands.calibration, "7E8", "EXAMPLE-002").joined(saved)
        for (result in listOf(after, before)) assertEquals(listOf(0x20), result.unresolved)
        assertEquals(emptyList(), first.joined(saved).says(ObdCommands.calibration, "7E8", "EXAMPLE-001").unresolved)
    }

    @Test fun anotherBusOrCarBringsNothing() {
        val saved = complete().saved().restored(car)
        val slow = DiscoveryResult(car).page("7E8", 0, more, on = Protocol.Can11Slow)
        assertEquals(listOf(0x20), slow.joined(saved).unresolved)
        assertFailsWith<IllegalArgumentException> { DiscoveryResult(VehicleScope()).joined(saved) }
    }

    @Test fun carsWithoutAVinAreComparedByEveryEcu() {
        val one = DiscoveryResult(car).page("7E8", 0, more).says(ObdCommands.calibration, "7E8", "EXAMPLE-001")
        assertTrue(one.saved().looksLike(complete().saved()))
        assertFalse(one.saved().looksLike(one.says(ObdCommands.calibration, "7E8", "EXAMPLE-002").saved()))
        assertFalse(one.saved().looksLike(one.page("7E8", 0, last).saved()))
        assertFalse(one.saved().looksLike(one.page("7E9", 0, more).saved()))
        // The first page alone is too little.
        val bare = DiscoveryResult(car).page("7E8", 0, more).saved()
        assertFalse(bare.looksLike(bare))
    }

    @Test fun onlyCompletePageChainsAreSavedForLateResponders() {
        val facts = complete().page("7E9", 0x20, last)
            .says(ObdCommands.calibration, "7E9", "EXAMPLE-002").saved()
        val late = facts.ecus.getValue("7E9")
        assertEquals(setOf("EXAMPLE-002"), late.calibrations?.value)
        assertTrue(late.pages.isEmpty())
        assertEquals(facts, facts.restored(car).saved())
        val alone = DiscoveryResult(car).page("7E9", 0x20, last)
            .says(ObdCommands.calibration, "7E9", "EXAMPLE-002").saved()
        assertFalse(alone.looksLike(alone))
    }

    @Test fun aReplyAddressNeedNotBeAnAllowedManufacturerTarget() {
        val found = DiscoveryResult(car).page("712", 0, last)
        assertFalse(bus.isEcu("712"))
        assertEquals(setOf("712"), found.saved().restored(car).described)
    }

    @Test fun impossibleFactsAreRefused() {
        fun refused(ecu: String, saved: SavedEcu) = assertFailsWith<IllegalArgumentException> { SavedFacts(Seen(bus, 1), mapOf(ecu to saved)) }
        refused("10", SavedEcu())
        refused("7E8", SavedEcu(vin = Seen("0".repeat(17), 1)))
        refused("7E8", SavedEcu(calibrations = Seen(setOf(" "), 1)))
        refused("7E8", SavedEcu(pages = mapOf(0x20 to Seen(last, 1))))
        refused("7E8", SavedEcu(pages = mapOf(0 to Seen(listOf(1, 2, 3), 1))))
        refused("7E8", SavedEcu(pages = mapOf(0 to Seen(last, 1), 5 to Seen(last, 1))))
        assertFailsWith<IllegalArgumentException> { SavedFacts(null, mapOf("7E8" to SavedEcu())) }
    }
}

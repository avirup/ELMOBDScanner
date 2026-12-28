package com.avirup.elmobd.core

import kotlin.test.*

class VehicleIdentityTest {
    // Invented.
    private val first = "TESTCAR0000000001"
    private val second = "TESTCAR0000000002"
    private val car = VehicleScope()
    private val nobody = VehicleIdentity(car)

    private fun reply(command: ReadCommand<*>, ecu: String, text: String) =
        EcuAnswer.Data(ecu, mapOf(command.widths.keys.single() to text.map { it.code }), null)
    private fun VehicleIdentity.vins(vararg texts: Pair<String, String>) =
        with(ObdCommands.vin, texts.map { (ecu, text) -> reply(ObdCommands.vin, ecu, text) }, 5, null)
    private fun VehicleIdentity.codes(vararg texts: Pair<String, String>) =
        with(ObdCommands.calibration, texts.map { (ecu, text) -> reply(ObdCommands.calibration, ecu, text) }, 5, null)
    private fun pages(vararg lists: Pair<String, List<Int>>, before: DiscoveryResult = DiscoveryResult(car)) =
        before.with(Protocol.Can11Fast, 0, lists.map { (ecu, bytes) ->
            EcuAnswer.Data(ecu, mapOf(0 to bytes), RequestItem.standard(0)) }, 5, null)
    // Load, coolant, engine speed and road speed.
    private val gearbox = listOf(0x18, 0x18, 0, 0)
    // The same and ignition timing.
    private val engine = listOf(0x18, 0x1C, 0, 0)

    @Test fun onlyARealVinCounts() {
        assertEquals(first, nobody.vins("7E8" to first).carVin(null))
        assertEquals(first, nobody.vins("7E8" to first.lowercase()).carVin(null))
        for (bad in listOf("0".repeat(17), "\u00FF".repeat(17), "\u0000".repeat(17), "TESTCAR000000000O", "TESTCAR 000000001", first.dropLast(1)))
            nobody.vins("7E8" to bad).let {
                assertNull(it.carVin(null), bad)
                assertTrue(it.lacks(ObdCommands.vin, "7E8"))
            }
    }

    @Test fun theMainEcuDecidesWhenVinsDisagree() {
        val both = nobody.vins("7E8" to first, "7E9" to second)
        assertNull(both.carVin(null))
        assertEquals(first, both.carVin("7E8"))
        assertEquals(second, both.carVin("7E9"))
        assertNull(both.carVin("7EA"))
        assertEquals(first, nobody.vins("7E8" to first, "7E9" to first).carVin(null))
    }

    @Test fun calibrationsAreTrimmedAndUnreadableOnesRefused() {
        val long = "EXAMPLE-001".padEnd(16, '\u0000') + "EXAMPLE-002     "
        assertEquals(mapOf("7E8" to setOf("EXAMPLE-001", "EXAMPLE-002")), nobody.codes("7E8" to long).calibrationsByEcu)
        for (bad in listOf("\u0000".repeat(16), " ".repeat(16), "\u0001".repeat(16)))
            assertEquals(emptyMap(), nobody.codes("7E8" to bad).calibrationsByEcu)
    }

    @Test fun aLostReplyErasesNothing() {
        val known = nobody.vins("7E8" to first).codes("7E8" to "EXAMPLE-001")
        for (bad in listOf(EcuAnswer.Damaged("7E8"), EcuAnswer.Waiting("7E8"), EcuAnswer.Refused("7E8", 0x12, 9, 2)))
            assertEquals(first, known.with(ObdCommands.vin, listOf(bad), 6, null).carVin(null))
        val later = nobody.over(known.reopened())
        assertEquals(first, later.carVin(null))
        assertEquals(Source.LocalCopy, later.vin("7E8").origin?.source)
        assertEquals(second, nobody.vins("7E8" to second).over(known.reopened()).carVin(null))
    }

    @Test fun aFinalRefusalEndsTheQuestion() {
        val refused = nobody.with(ObdCommands.vin, listOf(EcuAnswer.Refused("7E8", 0x12, 9, 2)), 6, null)
        assertFalse(refused.lacks(ObdCommands.vin, "7E8"))
        assertTrue(refused.lacks(ObdCommands.calibration, "7E8"))
        assertTrue(refused.lacks(ObdCommands.vin, "7E9"))
    }

    @Test fun aVinSettlesWhetherItIsTheSameCar() {
        val old = pages("7E8" to engine)
        val changed = pages("7E8" to gearbox, before = old.reopened())
        val before = nobody.vins("7E8" to first).codes("7E8" to "A")
        assertTrue(nobody.vins("7E8" to second).codes("7E8" to "A").isOtherCar(before, null, old, old))
        // Only the software is new.
        assertFalse(nobody.vins("7E8" to first).codes("7E8" to "B").isOtherCar(before, null, changed, old))
    }

    @Test fun withoutAVinAnyKnownDifferenceStartsAfresh() {
        val old = pages("7E8" to engine)
        val before = nobody.vins("7E8" to first).codes("7E8" to "A").reopened()
        val same = pages("7E8" to engine, before = old.reopened())
        assertTrue(nobody.codes("7E8" to "B").isOtherCar(before, null, same, old))
        assertTrue(nobody.isOtherCar(before, null, pages("7E8" to gearbox, before = old.reopened()), old))
        // Nothing to compare is no difference.
        assertFalse(nobody.isOtherCar(before, null, same, old))
        assertFalse(nobody.codes("7E8" to "A", "7E9" to "B").isOtherCar(before, null, same, old))
        assertFalse(nobody.codes("7E8" to "B").isOtherCar(nobody, null, same, old))
        assertFalse(nobody.isOtherCar(before, null, pages("7E9" to gearbox, before = old.reopened()), old))
    }
}

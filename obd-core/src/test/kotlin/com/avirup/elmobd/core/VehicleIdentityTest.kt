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
                assertTrue(it.lacks(ObdCommands.vin))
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
        val saved = known.reopened()
        assertEquals(first, saved.carVin(null))
        assertEquals(Source.LocalCopy, saved.vin("7E8").origin?.source)
        assertTrue(saved.lacks(ObdCommands.vin))
        assertEquals(second, saved.vins("7E8" to second).carVin(null))
    }

    @Test fun whatIsStillWorthAsking() {
        val refused = nobody.with(ObdCommands.vin, listOf(EcuAnswer.Refused("7E8", 0x12, 9, 2)), 6, null)
        assertFalse(refused.lacks(ObdCommands.vin))
        assertTrue(refused.lacks(ObdCommands.calibration))
        assertTrue(nobody.with(ObdCommands.vin, emptyList(), 6, null).lacks(ObdCommands.vin))
        val busy = listOf(reply(ObdCommands.vin, "7E8", first), EcuAnswer.Waiting("7E9"))
        assertTrue(nobody.with(ObdCommands.vin, busy, 6, null).lacks(ObdCommands.vin))
    }

    // What a reconnect finds, after the given first connection.
    private fun DiscoveryResult.again(pages: DiscoveryResult.() -> DiscoveryResult = { this },
                                      identity: VehicleIdentity.() -> VehicleIdentity = { this }): Boolean {
        val now = reopened().pages()
        return identity(now.identity).completed().isOtherCar(this.identity, null, now, this)
    }
    private fun seen(identity: VehicleIdentity.() -> VehicleIdentity): DiscoveryResult {
        var found = pages("7E8" to engine)
        val wanted = nobody.identity()
        for ((ecu, vin) in listOf("7E8", "7E9").map { it to wanted.vin(it) }) if (vin is Evidence.Known)
            found = found.with(ObdCommands.vin, listOf(reply(ObdCommands.vin, ecu, vin.value)), 5, null)
        for ((ecu, codes) in wanted.calibrationsByEcu)
            found = found.with(ObdCommands.calibration, listOf(reply(ObdCommands.calibration, ecu, codes.single())), 5, null)
        return found
    }
    private val otherPage: DiscoveryResult.() -> DiscoveryResult = { pages("7E8" to gearbox, before = this) }

    @Test fun aVinSettlesWhetherItIsTheSameCar() {
        val car = seen { vins("7E8" to first).codes("7E8" to "A") }
        assertTrue(car.again { vins("7E8" to second).codes("7E8" to "A") })
        // Only the software is new.
        assertFalse(car.again(otherPage) { vins("7E8" to first).codes("7E8" to "B") })
    }

    @Test fun withoutAVinAnyKnownDifferenceStartsAfresh() {
        val car = seen { vins("7E8" to first).codes("7E8" to "A") }
        assertTrue(car.again { codes("7E8" to "B") })
        assertTrue(car.again(otherPage))
        // Nothing to compare is no difference.
        assertFalse(car.again())
        assertFalse(car.again { codes("7E8" to "A", "7E9" to "B") })
        assertFalse(car.again({ pages("7E9" to gearbox, before = this) }))
        assertFalse(seen { this }.again { codes("7E8" to "B") })
        // Not before the app has stopped asking.
        val now = car.reopened().otherPage()
        assertFalse(now.isOtherCar(car, null))
        assertTrue(now.identified().isOtherCar(car, null))
    }

    // Only the gearbox with a used part answers after the reconnect.
    @Test fun aLostReplyOfTheMainEcuIsNotAnotherCar() {
        val before = nobody.vins("7E8" to first, "7E9" to second)
        val old = pages("7E8" to engine, "7E9" to gearbox)
        assertFalse(before.reopened().vins("7E9" to second).isOtherCar(before, "7E8", old, old))
        assertTrue(before.reopened().vins("7E8" to second, "7E9" to second).isOtherCar(before, "7E8", old, old))
    }

    @Test fun anotherCarKeepsOnlyWhatItSaid() {
        val before = pages("7E8" to engine, "7E9" to gearbox).with(ObdCommands.calibration, listOf(reply(ObdCommands.calibration, "7E9", "A")), 5, null)
        val now = pages("7E8" to gearbox, before = before.reopened()).with(ObdCommands.vin, listOf(reply(ObdCommands.vin, "7E8", second)), 5, null)
        val other = VehicleScope()
        val moved = now.movedTo(other)
        assertSame(other, moved.identity.vehicle)
        assertEquals(setOf("7E8"), moved.described)
        assertEquals(second, moved.identity.carVin(null))
        assertEquals(emptyMap(), moved.identity.calibrationsByEcu)
        assertSame(other, moved.page("7E8", 0).origin?.fact?.vehicle)
        assertSame(other, moved.protocol.origin?.fact?.vehicle)
        // Later replies fit in.
        assertIs<Evidence.Known<*>>(moved.with(Protocol.Can11Fast, 0, listOf(EcuAnswer.Data("7E8", mapOf(0 to engine), RequestItem.standard(0))), 6, null).page("7E8", 0))
    }
}

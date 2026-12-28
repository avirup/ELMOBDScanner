package com.avirup.elmobd.core

import kotlin.test.*

class MainEcuTest {
    private val car = VehicleScope()
    private fun pages(vararg lists: Pair<String, List<Int>>, before: DiscoveryResult = DiscoveryResult(car)) =
        before.with(Protocol.Can11Fast, 0, lists.map { (ecu, bytes) ->
            EcuAnswer.Data(ecu, mapOf(0 to bytes), RequestItem.standard(0)) }, 5, null)
    // Load, coolant, engine speed and road speed.
    private val gearbox = listOf(0x18, 0x18, 0, 0)
    // The same and ignition timing.
    private val engine = listOf(0x18, 0x1C, 0, 0)
    private val brakes = listOf(0, 0x08, 0, 0)
    private fun main(vararg lists: Pair<String, List<Int>>) = MainEcu.of(pages(*lists))

    @Test fun engineReadingsDecideAndNotTheOrder() {
        assertEquals(MainEcu.Open(emptySet()), MainEcu.of(DiscoveryResult(car)))
        assertEquals(MainEcu.Found("7E9", false), main("7E9" to gearbox))
        assertEquals(MainEcu.Found("7EA", false), main("7E8" to gearbox, "7EA" to engine))
        for (pid in listOf(0x06, 0x07, 0x0B, 0x0E, 0x10)) {
            val mask = 1L shl (32 - pid)
            val bytes = (24 downTo 0 step 8).map { (mask shr it and 0xFF).toInt() }
            assertEquals(MainEcu.Found("7E9", false), main("7E8" to gearbox, "7E9" to bytes), "$pid")
        }
    }

    @Test fun aTieIsNeverGuessed() {
        assertEquals(MainEcu.Open(setOf("7E8", "7EA")), main("7E8" to engine, "7E9" to gearbox, "7EA" to engine))
        assertEquals(MainEcu.Open(setOf("7E8", "7E9")), main("7E8" to gearbox, "7E9" to brakes))
    }

    @Test fun anEcuWithoutAFirstPageLeavesItOpen() {
        val waiting = pages("7E8" to engine).with(Protocol.Can11Fast, 0, listOf(EcuAnswer.Refused("7E9", 0x21, 1, 0)), 6, null)
        assertEquals(MainEcu.Open(setOf("7E8")), MainEcu.of(waiting))
    }

    @Test fun anEcuWithoutStandardReadingsDoesNotCount() {
        val refused = listOf(EcuAnswer.Refused("7EF", 0x11, 1, 0))
        assertEquals(MainEcu.Found("7E8", false), MainEcu.of(pages("7E8" to gearbox).with(Protocol.Can11Fast, 0, refused, 6, null)))
        assertEquals(MainEcu.Found("7E9", false),
            MainEcu.of(pages("7E8" to gearbox, "7E9" to engine).with(Protocol.Can11Fast, 0, refused, 6, null)))
    }

    // The engine did not answer after a reconnect. The gearbox does not take over.
    @Test fun aMissingEngineIsNotReplaced() {
        val both = pages("7E8" to engine, "7E9" to gearbox)
        assertEquals(MainEcu.Found("7E8", false), MainEcu.of(pages("7E9" to gearbox, before = both.reopened())))
    }

    @Test fun theDriversChoiceWinsWhileThatEcuExists() {
        val found = pages("7E8" to gearbox, "7E9" to brakes)
        assertEquals(MainEcu.Found("7E9", true), MainEcu.of(found, "7E9"))
        assertEquals(MainEcu.Open(setOf("7E8", "7E9")), MainEcu.of(found, "7EF"))
    }
}

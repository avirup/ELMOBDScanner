package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.FoundBlock
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.VehicleFileReader
import kotlin.test.*

class CarMapTest {
    private val car = DiscoveryResult(VehicleScope())
    // Supports 04, 05, 0C and 1E, and announces page 20. Only 1E has no formula.
    private val first = "7E806410018100005"
    private val second = "7E806412000020000"

    private fun DiscoveryResult.hears(page: Int, vararg lines: String) =
        with(Protocol.Can11Fast, page, ObdDecoder.readings(Protocol.Can11Fast.decode(lines.toList()), mapOf(page to 4)), 1, null)

    // An invented car.
    private fun file(protocol: String = "6") = VehicleFileReader().read("""
        {"format": 3, "id": "example.car", "version": 1, "name": "Example", "source": "Test", "licence": "None",
         "protocol": "$protocol", "ecus": [{"address": "7E8", "name": "Engine", "supports": ["0C", "2F"], "reads": [
           {"request": "2101", "bytes": 4, "values": [
             {"id": "engine.idleTarget", "name": "Idle target", "width": 8, "unit": "rpm", "confirmed": false},
             {"id": "engine.checked", "name": "Checked", "bit": 8, "width": 8, "unit": "x", "confirmed": true}]}]},
           {"address": "7E9", "supports": ["0C"]}]}""")

    private fun List<MapReading>.wires() = map { it.request.wire }

    @Test fun nothingIsKnownBeforeAnEcuAnswers() {
        assertEquals(emptyList(), CarMap.of(car).ecus)
        assertEquals(emptyList(), CarMap.of(car, file = file()).ecus)
    }

    @Test fun aReadingWithoutAFormulaStaysOnTheMap() {
        assertFalse(0x1E in MeasurementCatalogue.standard.pids)
        val ecu = CarMap.of(car.hears(0, first).hears(0x20, second)).ecus.single()
        assertEquals(listOf("0104", "0105", "010C", "012F"), ecu.decoded.wires())
        assertEquals(listOf("011E"), ecu.undecoded.wires())
        assertEquals(listOf("engine.rpm"), ecu.readings.single { it.request.item == 0x0C }.values.map { it.id })
        assertTrue(ecu.complete)
        assertTrue(ecu.answered)
        assertTrue(ecu.blocks.isEmpty())
    }

    @Test fun aMissingPageIsNotTheEndOfTheList() {
        val started = car.hears(0, first)
        assertFalse(CarMap.of(started).ecus.single().complete)
        // Silence and damage say nothing about the readings on that page.
        for (lines in listOf(emptyList(), listOf("7E80641")))
            assertFalse(CarMap.of(started.hears(0x20, *lines.toTypedArray())).ecus.single().complete)
        assertTrue(CarMap.of(car.hears(0, "7E806410018100000")).ecus.single().complete)
    }

    @Test fun theMainEcuComesFirstAndEcusStayApart() {
        val map = CarMap.of(car.hears(0, first, "7EA06410000100000", "7E906410000080000"), "7EA")
        assertEquals(listOf("7EA", "7E8", "7E9"), map.ecus.map { it.address })
        assertEquals(listOf(true, false, false), map.ecus.map { it.main })
        assertEquals(listOf(listOf("010C"), listOf("0104", "0105", "010C", "011E"), listOf("010D")), map.ecus.map { it.readings.wires() })
    }

    @Test fun theFileAddsItsBlocksButNoEcu() {
        val ecu = CarMap.of(car.hears(0, first), "7E8", file()).ecus.single()
        assertEquals("Engine", ecu.name)
        val block = ecu.blocks.single()
        assertEquals("2101", block.request.wire)
        assertEquals(4, block.bytes)
        assertEquals(listOf("engine.checked"), block.checked.map { it.id })
        assertEquals(listOf("engine.idleTarget"), block.unchecked.map { it.id })
        assertEquals(Source.VehicleFile, ecu.readings.single { it.request.item == 0x2F }.source)
        assertEquals(Source.Connection, ecu.readings.single { it.request.item == 0x0C }.source)
        // The car's own answer decides.
        val denied = CarMap.of(car.hears(0, first).hears(0x20, "7E806412000000000"), "7E8", file()).ecus.single()
        assertFalse(denied.readings.any { it.request.item == 0x2F })
    }

    @Test fun theScanAddsBlocksThatNoFileLists() {
        val searches = listOf(BlockSearch("7E8", 0x21, blocks = listOf(FoundBlock("2101", 9), FoundBlock("2102", 6))),
            BlockSearch("7E9", 0x21, blocks = listOf(FoundBlock("2103", 6))))
        fun blocks(file: VehicleFile?) = CarMap.of(car.hears(0, first), "7E8", file, searches = searches).ecus.single().blocks.map { it.request.wire to it.bytes }
        assertEquals(listOf("2101" to 9, "2102" to 6), blocks(null))
        // The file knows more about a block, so it wins.
        assertEquals(listOf("2101" to 4, "2102" to 6), blocks(file()))
    }

    @Test fun aFileForAnotherBusAddsNothing() {
        val ecu = CarMap.of(car.hears(0, first), file = file("8")).ecus.single()
        assertNull(ecu.name)
        assertTrue(ecu.blocks.isEmpty())
        assertEquals(listOf("0104", "0105", "010C", "011E"), ecu.readings.wires())
    }

    @Test fun savedFactsGiveTheSameMapWithoutAConnection() {
        val now = car.hears(0, first).hears(0x20, second)
        val saved = CarMap.of(now.saved().restored(VehicleScope()), "7E8", file()).ecus.single()
        assertEquals(CarMap.of(now, "7E8", file()).ecus.single().readings.wires(), saved.readings.wires())
        assertFalse(saved.answered)
        assertTrue(saved.complete)
        assertEquals(setOf(Source.LocalCopy), saved.readings.map { it.source }.toSet())
        assertEquals(1, saved.blocks.size)
    }
}

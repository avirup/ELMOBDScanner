package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.VehicleFileReader
import kotlin.test.*

class CapabilityResolverTest {
    private val resolver = CapabilityResolver()
    private val car = DiscoveryResult(VehicleScope())
    // Supports 04, 05, 0C and announces page 20.
    private val first = "7E806410018100001"

    private fun DiscoveryResult.hears(page: Int, vararg lines: String, protocol: Protocol = Protocol.Can11Fast) =
        with(protocol, page, ObdDecoder.readings(protocol.decode(lines.toList()), mapOf(page to 4)), 1, null)

    // An invented car. Page 20 is where file and car can disagree.
    private fun file(protocol: String = "6", ecu: String = "7E8", supports: String = """"0C", "2F"""",
                     value: String = "engine.idleTarget", unit: String = "rpm") = VehicleFileReader().read("""
        {"format": 3, "id": "example.car", "version": 1, "name": "Example", "source": "Test", "licence": "None",
         "protocol": "$protocol", "ecus": [{"address": "$ecu", "supports": [$supports], "reads": [
           {"request": "2101", "bytes": 4, "values": [
             {"id": "$value", "name": "Value", "width": 8, "unit": "$unit", "confirmed": ${value != "engine.idleTarget"}},
             {"id": "engine.checked", "name": "Checked", "bit": 8, "width": 8, "unit": "x", "confirmed": true}]}]}]}""")

    private fun List<Capability>.sources() = associate { it.measurement.id to it.source }
    private fun List<Capability>.find(id: String) = single { it.measurement.id == id }

    @Test fun withoutAFileTheCarFillsTheList() {
        assertEquals(emptyList(), resolver.resolve(car))
        val list = resolver.resolve(car.hears(0, first))
        assertEquals(mapOf("engine.load" to Source.Connection, "engine.coolant" to Source.Connection,
            "engine.rpm" to Source.Connection), list.sources())
        val rpm = list.find("engine.rpm")
        assertEquals("7E8", rpm.ecu)
        assertEquals(RequestItem(1, 0x0C), rpm.request)
        assertTrue(rpm.confirmed)
        // One request can carry several values.
        val both = resolver.resolve(car.hears(0, "7E806410020000000"))
        assertEquals(setOf("fuel.status", "fuel.status2"), both.map { it.measurement.id }.toSet())
    }

    @Test fun aFittingFileAddsWhatTheCarHasNotSaidYet() {
        val list = resolver.resolve(car.hears(0, first), file())
        assertEquals(Source.Connection, list.find("engine.rpm").source)
        assertEquals(Source.VehicleFile, list.find("fuel.level").source)
        val special = list.find("engine.idleTarget")
        assertEquals(RequestItem(0x21, 1), special.request)
        assertFalse(special.confirmed)
        assertTrue(list.find("engine.checked").confirmed)
    }

    @Test fun theCarsAnswerReplacesTheFile() {
        val before = car.hears(0, first)
        val confirmed = before.hears(0x20, "7E806412000020000")
        assertEquals(Source.Connection, resolver.resolve(confirmed, file()).find("fuel.level").source)
        val denied = before.hears(0x20, "7E806412000000000")
        assertFalse(resolver.resolve(denied, file()).any { it.measurement.id == "fuel.level" })
        // No further page was announced, so the car has none of its readings.
        assertFalse(resolver.resolve(car.hears(0, "7E806410018100000"), file()).any { it.measurement.id == "fuel.level" })
        // A page without a complete answer changes nothing.
        for (lines in listOf(emptyList(), listOf("7E80641"), listOf("7E8037F0112")))
            assertEquals(Source.VehicleFile, resolver.resolve(before.hears(0x20, *lines.toTypedArray()), file()).find("fuel.level").source)
    }

    @Test fun aFileForAnotherCarAddsNothing() {
        val found = car.hears(0, first)
        val alone = resolver.resolve(found).sources()
        for (other in listOf(file(protocol = "8"), file(ecu = "7E9"), file(protocol = "7", ecu = "18DAF110")))
            assertEquals(alone, resolver.resolve(found, other).sources())
        assertEquals(emptyList(), resolver.resolve(car, file()))
    }

    @Test fun aStandardReadingIsPreferredOnTheSameEcu() {
        val rpm = file(supports = "", value = "engine.rpm")
        assertEquals(RequestItem(1, 0x0C), resolver.resolve(car.hears(0, first), rpm).find("engine.rpm").request)
        // Without it, the file's own reading is used.
        val lacking = resolver.resolve(car.hears(0, "7E806410018000000"), rpm).find("engine.rpm")
        assertEquals(RequestItem(0x21, 1), lacking.request)
        assertEquals(Source.VehicleFile, lacking.source)
    }

    @Test fun anUnchangedEcuKeepsItsCapabilities() {
        val initial = car.hears(0, first, "7E906410000100000")
        val fromSecond = resolver.resolve(initial).single { it.ecu == "7E9" }
        val updated = initial.hears(0x20, "7E806412000020000")
        assertSame(fromSecond, resolver.resolve(updated).single { it.ecu == "7E9" })
        assertEquals(Source.Connection, resolver.resolve(updated).find("fuel.level").source)
    }

    @Test fun ecusStayApart() {
        val list = resolver.resolve(car.hears(0, first, "7E906410000100000"), file())
        assertEquals(listOf("7E8", "7E9"), list.filter { it.measurement.id == "engine.rpm" }.map { it.ecu })
        assertEquals(listOf("engine.rpm"), list.filter { it.ecu == "7E9" }.map { it.measurement.id })
    }

    @Test fun aMissingBitmapDoesNotAuthorizeAManufacturerFallback() {
        val model = file(supports = "", value = "fuel.level", unit = "%")
        val found = car.hears(0, first)
        for (result in listOf(found, found.hears(0x20), found.hears(0x20, "7E8037F0112"))) {
            val list = resolver.resolve(result, model)
            assertFalse(list.any { it.measurement.id == "fuel.level" })
            assertEquals(Source.VehicleFile, list.find("engine.checked").source)
        }
        val denied = found.hears(0x20, "7E806412000000000")
        assertEquals(RequestItem(0x21, 1), resolver.resolve(denied, model).find("fuel.level").request)
    }
}

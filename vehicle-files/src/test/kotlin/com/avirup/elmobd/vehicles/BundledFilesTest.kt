package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.*
import java.io.File
import kotlin.test.*

// The files that come with the app. The expected values follow from the recorded evidence, not from the files.
class BundledFilesTest {
    private val files = File("src/main/resources/vehicles").listFiles().orEmpty()
        .associate { it.name to VehicleFileReader().read(it.readText()) }

    @Test fun everyFileIsNamedAfterItsId() {
        assertTrue(files.isNotEmpty())
        for ((name, file) in files) assertEquals("${file.id}.json", name)
    }

    private val eon = files.getValue("hyundai.eon-0.8-petrol.json")
    private val engine = eon.ecus.single()

    private fun values(request: String, bytes: Int, vararg data: Pair<Int, Int>) =
        engine.reads.single { it.request == ManufacturerReads.parse(request) }.layout
            .values(MutableList(bytes) { 0 }.also { for ((index, byte) in data) it[index] = byte })
    private fun number(value: MeasuredValue?) = assertIs<MeasuredValue.Number>(value).value
    private fun label(value: MeasuredValue?) = assertIs<MeasuredValue.Code>(value).label

    @Test fun eonSupportsWhatTheCarListed() {
        assertEquals(Protocol.Can11Fast, eon.protocol)
        val listed = mapOf(0x00 to "BC3EB013", 0x20 to "8005A001", 0x40 to "68000000")
            .flatMap { (page, mask) -> SupportBitmap(page, mask.chunked(2).map { it.toInt(16) }).pids }
        assertEquals(listed.toSet(), engine.supports)
        assertEquals(23, engine.supports.size)
    }

    @Test fun eonValuesComeFromTheRecordedBytes() {
        // 3,440 / 4, 7,936 / 256, 180 and 104 × 0.75 - 48, and 20 × 100 / 255.
        val main = values("2101", 38, 7 to 0x70, 8 to 0x0D, 9 to 84, 4 to 194, 14 to 0x00, 15 to 0x01, 16 to 0x00, 17 to 0x1F,
            20 to 20, 23 to 0x00, 24 to 0x02, 25 to 180, 31 to 0x00, 32 to 0x03, 33 to 104)
        val expected = mapOf("engine.rpm" to 860.0, "intake.map" to 31.0, "engine.coolant" to 87.0,
            "intake.temperature" to 30.0, "intake.throttle" to 7.843, "engine.idleTarget" to 840.0,
            "electrical.supplyVoltage" to 13.215, "intake.mapSensorVoltage" to 1.25,
            "engine.coolantSensorVoltage" to 2.5, "intake.temperatureSensorVoltage" to 3.75)
        assertEquals(expected.keys, main.keys)
        for ((id, value) in expected) assertEquals(value, number(main[id]), 0.001, id)

        val fuel = values("2102", 38, 4 to 125, 12 to 40, 22 to 3, 23 to 1)
        assertEquals(50.0, number(fuel["vehicle.speed"]))
        assertEquals(0.451, number(fuel["emissions.upstreamOxygen"]), 0.001)
        assertEquals(259.0, number(fuel["fuel.injectionCount"]))
    }

    @Test fun eonSwitchesKeepUnknownCodesUnknown() {
        fun switches(byte: Int) = values("2103", 8, 5 to byte).let { label(it["lights.highBeam"]) to label(it["intake.closedThrottle"]) }
        assertEquals("Off" to "No", switches(0x02))
        assertEquals("Off" to "Yes", switches(0x06))
        assertEquals("On" to "No", switches(0x12))
        assertEquals("On" to "Yes", switches(0x16))

        fun accessories(byte: Int) = values("2104", 8, 4 to byte).let { label(it["climate.airConditioning"]) to label(it["engine.fan"]) }
        assertEquals("Off" to "Off", accessories(0))
        assertEquals("Off" to "On", accessories(0x20))
        assertEquals("On" to "On", accessories(0x27))
        for (code in listOf(0x03, 0x07, 0x24)) assertEquals(null to null, accessories(code))

        for (gear in 1..5) assertEquals("$gear", label(values("2110", 25, 17 to gear)["transmission.gear"]))
        // Also seen while moving, so it is not neutral.
        assertNull(label(values("2110", 25, 17 to 0)["transmission.gear"]))
    }

    // A standard ID would present a guess as the real thing.
    @Test fun eonConfirmsOnlyWhatMatchedAStandardReading() {
        val confirmed = engine.reads.flatMap { it.confirmed }.toSet()
        assertEquals(setOf("engine.rpm", "intake.map", "engine.coolant", "intake.temperature", "intake.throttle", "vehicle.speed"), confirmed)
        for (field in engine.reads.flatMap { it.layout.fields })
            assertEquals(field.id in confirmed, MeasurementCatalogue.standard.find(field.id) != null, field.id)
    }
}

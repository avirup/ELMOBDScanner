package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class CarStoreTest {

    @Test fun serialIsOptionalAndSurvivesARecordRoundTrip() {
        val old = RecordJson.car("""{"format":5,"id":"one","name":"Mine"}""")
        assertNull(old.engineSerial)
        val serial = EngineSerial("EXAMPLE-123", "7E8", 5, "Example")
        val restored = RecordJson.car(RecordJson.text(old.copy(engineSerial = serial)))
        assertEquals(serial, restored.engineSerial)
        assertEquals("Mine", restored.name)
        assertFalse(serial.value in restored.toString())
    }

    private val folder = Files.createTempDirectory("cars").toFile()
    private val store = CarStore(File(folder, "saved"))
    private fun path(name: String) = File(folder, "saved/$name")
    @AfterTest fun clean() { folder.deleteRecursively() }

    // Invented.
    private val vin = "TESTCAR0000000001"
    private val firmware = Firmware("ELM327 v1.5", "1.5")
    private val car = CarRecord("one", vin, setOf("AA:BB"), "My car", CarRecord.FileDecision(null), "example.car", "7E8",
        SavedFacts(Seen(Protocol.Can11Fast, 7, firmware), mapOf(
            "7E8" to SavedEcu(Seen(vin, 8, firmware), Seen(setOf("A", "B"), 9), mapOf(0 to Seen(listOf(0, 255, 16, 1), 7), 0x20 to Seen(listOf(0, 0, 0, 0), 7))),
            "7E9" to SavedEcu())),
        Tuning(mapOf("engine.rpm" to GaugeLimits(high = 6500.0), "engine.coolant" to GaugeLimits(40.0, 120.0, 110.0)), 8000.0, listOf(140.0, 85.0)))
    private val adapters = listOf(AdapterRecord("AA:BB", "OBDII", "ELM327 v1.5", Protocol.Can11Fast, 7), AdapterRecord("CC:DD"))

    @Test fun recordsComeBackAsTheyWere() {
        assertEquals(emptyList(), store.load().cars)
        val bare = CarRecord("two")
        store.save(car)
        store.save(bare)
        store.save(adapters)
        val back = CarStore(File(folder, "saved")).load()
        assertEquals(listOf(car, bare), back.cars)
        assertEquals(adapters, back.adapters)
        assertEquals(0, back.damaged)
        assertEquals(7, back.cars[0].lastSeen)
        store.delete("one")
        store.delete("one")
        assertEquals(listOf(bare), store.load().cars)
    }

    @Test fun versionTwoKeepsItsGearingAndLimits() {
        val old = RecordJson.car("""{"format":2,"id":"old","rpmTop":8000,"gearing":[140,85]}""")
        assertEquals(Tuning(rpmTop = 8000.0, gearing = listOf(140.0, 85.0)), old.tuning)
    }

    @Test fun aRecordOfTheFirstFormatStillLoads() {
        File(folder, "saved").mkdirs()
        path("car-old.json").writeText("""{"format":1,"id":"old","name":"Mine","mainEcu":"7E8"}""")
        assertEquals(CarRecord("old", name = "Mine", mainEcu = "7E8"), store.load().cars.single())
    }

    // Earlier versions stored the adapter's address with every fact.
    @Test fun aFactWithAnAdapterAddressStillLoads() {
        val old = RecordJson.text(car).replace("\"at\":7", "\"at\":7,\"adapter\":\"AA:BB\"")
        assertTrue("\"adapter\"" in old)
        assertEquals(car, RecordJson.car(old))
        assertFalse("\"adapter\"" in RecordJson.text(RecordJson.car(old)))
    }

    // Now wins over saved, and a grown scale never shrinks.
    @Test fun tuningIsCombined() {
        val saved = Tuning(mapOf("a.a" to GaugeLimits(1.0), "b.b" to GaugeLimits(2.0)), 9000.0, listOf(140.0, 85.0))
        assertEquals(Tuning(mapOf("a.a" to GaugeLimits(3.0), "b.b" to GaugeLimits(2.0)), 9000.0, listOf(140.0, 85.0)),
            Tuning(mapOf("a.a" to GaugeLimits(3.0)), 8000.0).over(saved))
        assertEquals(saved, Tuning().over(saved))
    }

    // "Undecided" and "no file" are different decisions.
    @Test fun undecidedIsNotNoFile() {
        store.save(car.copy(file = null))
        assertNull(store.load().cars.single().file)
        store.save(car.copy(file = CarRecord.FileDecision("example.car")))
        assertEquals("example.car", store.load().cars.single().file?.id)
    }

    @Test fun aDamagedRecordIsSetAsideAndTheOthersStay() {
        store.save(car)
        store.save(CarRecord("two"))
        val whole = path("car-one.json").readText()
        val bad = listOf(whole.dropLast(20), "", "[]", """{"id":"one"}""", """{"format":0,"id":"one"}""", """{"format":"x","id":"one"}""",
            """{"format":1,"id":"other"}""", whole.replace("\"00\":", "\"0\":"), whole.replace("00FF1001", "00FF"), whole.replace("7E9", "XYZ"),
            whole.replace(vin, "short"), whole.replace("110.0", "130.0"), whole.replace("85.0", "139.0"), " ".repeat(300_000) + whole)
        for (text in bad) {
            path("car-one.json").writeText(text)
            val found = store.load()
            assertEquals(listOf("two"), found.cars.map { it.id }, text.take(80))
            assertEquals(1, found.damaged)
            assertEquals(text, path("car-one.json.damaged").readText())
            assertEquals(0, store.load().damaged)
        }
    }

    @Test fun aBadIdOrTopLevelVinAffectsOnlyThatFile() {
        store.save(car)
        path("car-two.json").writeText("""{"format":1,"id":"../two"}""")
        path("car-three.json").writeText("""{"format":1,"id":"three","vin":"short"}""")
        val found = store.load()
        assertEquals(2, found.damaged)
        assertEquals(listOf(car), found.cars)
    }

    @Test fun anOversizedWriteKeepsThePreviousRecord() {
        store.save(car)
        assertFailsWith<IOException> { store.save(car.copy(name = "é".repeat(140_000))) }
        assertEquals(listOf(car), store.load().cars)
    }

    @Test fun aNewerRecordIsLeftAlone() {
        store.save(car)
        val car = """{"format":7,"id":"one","new":true}"""
        val list = """{"format":2,"adapters":{}}"""
        path("car-one.json").writeText(car)
        path("adapters.json").writeText(list)
        val found = store.load()
        assertEquals(0, found.cars.size + found.damaged)
        store.save(adapters)
        store.save(CarRecord("one"))
        store.delete("one")
        assertEquals(car, path("car-one.json").readText())
        assertEquals(list, path("adapters.json").readText())
    }

    @Test fun aFailedWriteKeepsTheOldRecord() {
        store.save(car)
        // A folder in the way makes the write fail.
        path("car-one.json.part").mkdir()
        assertFailsWith<IOException> { store.save(car.copy(name = "New")) }
        assertEquals(car, store.load().cars.single())
        store.save(car.copy(name = "New"))
        assertEquals("New", store.load().cars.single().name)
        assertFailsWith<IOException> { CarStore(path("car-one.json")).save(car) }
    }

    @Test fun halfAWriteIsIgnoredAndPrivateDataStaysOutOfNamesAndMessages() {
        store.save(car)
        path("car-two.json.part").writeText("{")
        assertEquals(1, store.load().cars.size)
        assertFalse(folder.walk().any { vin in it.name })
        assertFalse(vin in car.toString())
        assertFalse("AA:BB" in adapters.toString())
        assertFailsWith<IllegalArgumentException> { store.save(CarRecord("../out")) }
    }
}

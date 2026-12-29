package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.*
import kotlin.test.*

class VehicleFileReaderTest {
    private val reader = VehicleFileReader()
    // The car of the design document. It is invented.
    private val example = checkNotNull(javaClass.getResource("/example-city.json")).readText()
    private val smallest = """{"format": 3, "id": "a.b", "version": 1, "name": "A", "source": "S", "licence": "L"}"""

    private fun changed(from: String, to: String): String {
        assertTrue(from in example, from)
        return example.replaceFirst(from, to)
    }
    private fun refusal(text: String) = assertNotNull(assertFailsWith<VehicleFileError>(text) { reader.read(text) }.message)

    @Test fun identityRetriesAreRestrictedToFormatFiveAndKnownReads() {
        fun file(format: Int, key: String, value: String) =
            smallest.replace("3,", """$format, "identity":{"$key":"$value"},""")
        assertEquals("0902", reader.read(file(5, "vin", "0902")).identity.vin)
        assertEquals("22F190", reader.read(smallest).identity.vin)
        refusal(file(4, "vin", "0902"))
        refusal(file(5, "vin", "22F18C"))
        refusal(file(5, "serial", "22F190"))
        refusal(file(5, "vin", "ATZ"))
    }

    @Test fun readsTheExampleOfTheDesign() {
        val file = reader.read(example)
        assertEquals("example.city-1.0-petrol", file.id)
        assertEquals(2012..2018, file.covers?.years)
        assertEquals(Energy.Petrol, file.vehicle?.energy)
        assertEquals(Protocol.Can11Fast, file.protocol)
        val ecu = file.ecus.single()
        assertEquals("7E8", ecu.address)
        assertEquals(setOf("EXAMPLE-001"), ecu.calibrations)
        assertEquals(setOf(4, 5, 0x0B, 0x0C, 0x0D), ecu.supports)
        val read = ecu.reads.single()
        assertEquals(RequestItem(0x21, 1), read.request)
        assertEquals(emptySet(), read.confirmed)
        val data = MutableList(38) { 0 }.also { it[9] = 84 }
        assertEquals(mapOf("engine.idleTarget" to MeasuredValue.Number(840.0)), read.layout.values(data))
        assertFailsWith<IllegalArgumentException> { read.layout.values(data.drop(1)) }
    }

    // The car fills in the rest, so a file may know no more than a name.
    @Test fun mostEntriesAreOptional() {
        val file = reader.read(smallest)
        assertNull(file.protocol)
        assertNull(file.covers)
        assertEquals(emptyList(), file.ecus)
        for (entry in listOf("id", "version", "name", "source", "licence"))
            assertTrue("'$entry'" in refusal(smallest.replace(Regex("\"$entry\": [^,}]+,?"), "").replace(", }", "}")), entry)
    }

    @Test fun aFileOfTheOldAppIsRefusedForItsFormat() {
        for (old in listOf("1", "2")) assertEquals("Format $old cannot be read, only 3, 4, 5",
            refusal("""{"format": $old, "needs": [], "id": "a.b"}"""))
        assertEquals("Format null cannot be read, only 3, 4, 5", refusal("{}"))
        refusal("not a file")
        refusal("[]")
        refusal("")
    }

    @Test fun aMistakeNamesItsEntry() {
        fun check(from: String, to: String, vararg parts: String) {
            val message = refusal(changed(from, to))
            for (part in parts) assertTrue(part in message, "$to: $message")
            assertFalse('\n' in message)
        }
        check("\"supports\"", "\"suports\"", "suports")
        check("\"width\": 8", "\"wdith\": 8", "wdith")
        check("example.city", "Example City", "id")
        check("\"version\": 1", "\"version\": 0", "version")
        check("[2012, 2018]", "[2018, 2012]", "covers", "years")
        check("\"petrol\", \"engineCc\"", "\"coal\", \"engineCc\"", "coal")
        check("998", "0", "engineCc")
        check("\"protocol\": \"6\"", "\"protocol\": \"A\"", "protocol")
        check("\"protocol\": \"6\",", "", "protocol")
        check("\"protocol\": \"6\"", "\"protocol\": \"7\"", "ECU 7E8", "address")
        check("7E8", "7E0", "ECU 7E0", "address")
        check("\"0B\"", "\"04\"", "ECU 7E8", "04", "twice")
        check("\"0B\"", "\"20\"", "ECU 7E8", "20")
        check("\"0B\"", "\"0b\"", "ECU 7E8", "0b")
        check("\"bytes\": 38", "\"bytes\": 9", "request 2101", "engine.idleTarget")
        check("\"bytes\": 38", "\"bytes\": 4094", "request 2101", "bytes")
        check(", \"confirmed\": false", "", "engine.idleTarget", "confirmed")
        check("engine.idleTarget", "engine.coolant", "engine.coolant", "°C")
        check("\"unit\": \"rpm\"", "\"stateTable\": \"fuelSystem\"", "fuelSystem")
        check("\"name\": \"Engine\"", "\"name\": \" \"", "ECU 7E8", "name")
    }

    // Everything that could change the car, reach another module or show who owns it.
    @Test fun onlyHarmlessRequestsAreAccepted() {
        for (bad in listOf("04", "14FFFF", "2E0100", "2701", "1003", "3101", "0902", "010C", "21", "210", "21011", "2201",
            "2101 ", "ATZ", "22F190", "22F18C", "2180", "2181")) assertTrue("request $bad" in refusal(changed("2101", bad)), bad)
        val two = reader.read(changed("2101", "220105")).ecus.single().reads.single().request
        assertEquals(RequestItem(0x22, 0x0105), two)
        assertTrue("CAN" in refusal(changed("\"protocol\": \"6\"", "\"protocol\": \"4\"").replace("7E8", "10")))
    }

    @Test fun rejectsPrivateTextAfterDecodingEscapes() {
        val token = "a".repeat(16) + "1"
        for (text in listOf(token, token.uppercase(), token.dropLast(1) + "\\u0031")) {
            val error = refusal(changed("Example City", text))
            assertTrue("VIN" in error)
            assertFalse(token in error.lowercase())
        }
    }

    @Test fun checksUtf8BytesAndCalibrationLength() {
        val limit = 256 * 1024
        val padded = smallest.padEnd(limit)
        assertEquals("a.b", reader.read(padded).id)
        assertTrue("large" in refusal(padded.replace("A", "é")))
        assertTrue("calibration" in refusal(changed("EXAMPLE-001", "X".repeat(17))))
    }

    @Test fun refusesDuplicateKeysEvenWithEscapes() {
        for (key in listOf("request", "reque\\u0073t")) {
            assertTrue("Repeated" in refusal(changed("\"request\"", "\"$key\": \"04\", \"request\"")))
        }
        refusal(changed("\"factor\": 10, \"unit\": \"rpm\"", "\"states\": {\"1\":\"A\", \"01\":\"B\"}"))
        refusal(changed("\"format\": 3", "\"format\": \"3\""))
        refusal(changed("\"format\": 3", "\"format\": 1, \"format\": 3"))
        assertEquals("A \"{x}\"", reader.read(smallest.replace("A", "A \\\"{x}\\\"")).name)
    }

    @Test fun protectsValidatedCollections() {
        val file = reader.read(changed("false", "true").replace("\"EXAMPLE-001\"", "\"A\", \"B\""))
        val ecu = file.ecus.single()
        val read = ecu.reads.single()
        for (items in listOf(file.ecus, ecu.calibrations, ecu.supports, ecu.reads, read.confirmed, read.layout.fields))
            assertFailsWith<UnsupportedOperationException> { (items as MutableCollection<*>).clear() }
    }

    @Test fun standardReadingsNeedAFormulaAndMatchingMeaning() {
        refusal(changed("\"0B\"", "\"FF\""))
        val flags = changed("engine.idleTarget", "emissions.mil")
            .replace("\"factor\": 10, \"unit\": \"rpm\"", "\"flags\": [\"A\"]")
            .replace("\"width\": 8", "\"width\": 1")
        assertTrue("emissions.mil" in refusal(flags))
    }

    @Test fun gaugesAndGearingNeedFormatFour() {
        fun four(entries: String) = changed("\"format\": 3", "\"format\": 4").replace("\"protocol\"", "$entries, \"protocol\"")
        assertEquals(emptyMap(), reader.read(example).gauges)
        assertEquals(emptyList(), reader.read(example.replace("\"format\": 3", "\"format\": 4")).gearing)
        val gauges = "\"gauges\": {\"engine.rpm\": {\"high\": 6500, \"redFrom\": 5800}, \"engine.idleTarget\": {\"low\": 400}}"
        val file = reader.read(four("$gauges, \"gearing\": [140, 85.5, 58]"))
        assertEquals(GaugeLimits(null, 6500.0, 5800.0), file.gauges["engine.rpm"])
        assertEquals(GaugeLimits(low = 400.0), file.gauges["engine.idleTarget"])
        assertEquals(listOf(140.0, 85.5, 58.0), file.gearing)
        refusal(example.replace("\"protocol\"", "$gauges, \"protocol\""))
        for (bad in listOf("{}", "{\"high\": 5000, \"redFrom\": 6000}", "{\"low\": 1, \"high\": 1}", "{\"redfrom\": 6000}", "{\"high\": \"many\"}"))
            refusal(four("\"gauges\": {\"engine.rpm\": $bad}"))
        for (id in listOf("engine.unknown", "emissions.mil"))
            assertTrue(id in refusal(four("\"gauges\": {\"$id\": {\"high\": 1}}")), id)
        for (bad in listOf("[140]", "[85, 140]", "[60, 55]", "[1000, 50]", "[140, -80]"))
            assertTrue("gearing" in refusal(four("\"gearing\": $bad")), bad)
    }

    @Test fun nothingIsListedTwice() {
        val ecu = example.substring(example.indexOf("    { \"address\""), example.indexOf("\n  ]\n}"))
        assertTrue("ECU 7E8" in refusal(example.replace(ecu, "$ecu,\n$ecu")))
        assertEquals(2, reader.read(example.replace(ecu, "$ecu,\n${ecu.replace("7E8", "7E9")}")).ecus.size)
        val other = ecu.replace("7E8", "7E9").replace("rpm", "km/h")
        assertTrue("engine.idleTarget" in refusal(example.replace(ecu, "$ecu,\n$other")))
        val read = ecu.substring(ecu.indexOf("{ \"request\""), ecu.lastIndexOf("] }"))
        assertTrue("2101" in refusal(example.replace(read, "$read, $read")))
        assertTrue("engine.idleTarget" in refusal(example.replace(read, "$read, ${read.replace("2101", "2102")}")))
    }

    // A manufacturer's copy of a standard reading keeps the standard unit.
    @Test fun aStandardIdMayBeUsedWithItsOwnUnit() {
        assertTrue("confirmed" in refusal(changed("engine.idleTarget", "engine.rpm")))
        val read = reader.read(changed("engine.idleTarget", "engine.rpm").replace("false", "true")).ecus.single().reads.single()
        assertEquals(setOf("engine.rpm"), read.confirmed)
    }

    @Test fun olderCarsCanListTheirStandardReadings() {
        val reads = example.substring(example.indexOf(",\n      \"reads\""), example.indexOf(" }\n  ]\n}"))
        val file = reader.read(example.replace(reads, "").replace("\"protocol\": \"6\"", "\"protocol\": \"5\"").replace("7E8", "10"))
        assertEquals(Protocol.KwpFastStart, file.protocol)
        assertEquals("10", file.ecus.single().address)
    }
}

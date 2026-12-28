package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.SupportBitmap
import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.*

class BundledFilesTest {
    private val files = BundledTestData.files

    @Test fun everyFileHasExamplesAndIsNamedAfterItsId() {
        val names = File("src/main/resources/vehicles").listFiles().orEmpty().map { it.name }.toSet() - "index.txt"
        assertTrue(names.isNotEmpty())
        assertEquals(names, files.map { "${it.id}.json" }.toSet())
        assertEquals(files.map { it.id }.toSet(), BundledFiles.all.map { it.id }.toSet())
        assertEquals(names.size, BundledFiles.all.size)
    }

    // Otherwise the app could not choose between them.
    @Test fun noTwoFilesShareAnEcuAndItsSoftware() {
        for (file in BundledFiles.all) for (ecu in file.ecus) for (one in ecu.calibrations) {
            val bus = checkNotNull(file.protocol)
            assertEquals(listOf(file), BundledFiles.all.filter { it.fits(bus, mapOf(ecu.address to setOf(one))) })
        }
    }

    @Test fun busAddressAndSoftwareMustAllAgree() {
        val file = VehicleFileReader().read("""{"format": 3, "id": "example.car", "version": 1, "name": "Example",
            "source": "Test", "licence": "None", "protocol": "6", "ecus": [
            {"address": "7E8", "calibrations": ["A", "B"]}, {"address": "7E9", "calibrations": ["C"]}, {"address": "7EA"}]}""")
        val can = Protocol.Can11Fast
        assertTrue(file.fits(can, mapOf("7E8" to setOf("X", "B"))))
        assertTrue(file.fits(can, mapOf("7E8" to setOf("X"), "7E9" to setOf("C"))))
        assertFalse(file.fits(Protocol.Can11Slow, mapOf("7E8" to setOf("A"))))
        for (other in listOf(emptyMap(), mapOf("7E8" to emptySet()), mapOf("7E8" to setOf("C")), mapOf("7EA" to setOf("A"))))
            assertFalse(file.fits(can, other), "$other")
    }

    @Test fun supportMatchesRecordedBitmaps() {
        for (file in files) {
            val example = BundledTestData.examples.getValue(file.id).jsonObject
            assertEquals(example["protocol"]?.jsonPrimitive?.contentOrNull, file.protocol?.code?.toString())
            assertEquals(example.getValue("ecus").jsonObject.keys, file.ecus.map { it.address }.toSet())
            for (ecu in file.ecus) {
                val pages = BundledTestData.ecu(file, ecu).getValue("pages").jsonObject
                val listed = pages.flatMap { (page, mask) ->
                    SupportBitmap(page.toInt(16), mask.jsonPrimitive.content.chunked(2).map { it.toInt(16) }).pids
                }
                assertEquals(listed.toSet(), ecu.supports)
            }
        }
    }

    @Test fun allFieldsMatchTheExamplesIncludingUnknownCodes() {
        for (file in files) for (ecu in file.ecus) {
            val reads = BundledTestData.ecu(file, ecu).getValue("reads").jsonObject
            assertEquals(reads.keys, ecu.reads.map { it.request.wire }.toSet())
            for (read in ecu.reads) {
                val samples = BundledTestData.samples(file, ecu, read)
                assertTrue(samples.isNotEmpty())
                for (sample in samples) {
                    val values = read.layout.values(BundledTestData.bytes(sample))
                    assertEquals(sample.jsonObject.getValue("values").jsonObject.keys, values.keys)
                    BundledTestData.checkValues(sample, values::get)
                }
            }
        }
    }

    @Test fun onlyVerifiedFieldsAreConfirmed() {
        for (file in files) for (ecu in file.ecus) {
            val confirmed = BundledTestData.ecu(file, ecu).getValue("confirmed").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(confirmed.toSet(), ecu.reads.flatMap { it.confirmed }.toSet())
        }
    }
}

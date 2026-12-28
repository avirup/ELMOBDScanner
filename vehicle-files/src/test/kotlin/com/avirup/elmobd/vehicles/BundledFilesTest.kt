package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.SupportBitmap
import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.*

class BundledFilesTest {
    private val files = BundledTestData.files

    @Test fun everyFileHasExamplesAndIsNamedAfterItsId() {
        val names = File("src/main/resources/vehicles").listFiles().orEmpty().map { it.name }.toSet()
        assertTrue(names.isNotEmpty())
        assertEquals(names, files.map { "${it.id}.json" }.toSet())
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

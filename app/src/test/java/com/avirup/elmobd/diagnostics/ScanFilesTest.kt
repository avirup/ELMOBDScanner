package com.avirup.elmobd.diagnostics

import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.EcuScan
import com.avirup.elmobd.engine.FaultList
import com.avirup.elmobd.engine.ScanEnd
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class ScanFilesTest {
    private val folder = Files.createTempDirectory("scans").toFile()
    @AfterTest fun clean() { folder.deleteRecursively() }

    private val id = "00000000-0000-0000-0000-000000000001"
    private val file = File(folder, "$id.json")
    private val scan = DiagnosticScan(id, 5, "car", "Example", '6', listOf(EcuScan("7E8",
        mapOf(FaultKind.Stored to FaultList(listOf("P0301"), true), FaultKind.Pending to FaultList(emptyList(), false)),
        setOf(FaultKind.Permanent), listOf(0x81, 7, 0x61, 0), "P0301", mapOf(12 to listOf(0x1A, 0xF8)),
        mapOf(1 to listOf(1, 1, 0x0B, 1, 0xF4, 0, 0, 3, 0xE8)), setOf("EXAMPLE-001"), listOf("1234ABCD"), "ECM")), ScanEnd.Stopped)

    @Test fun everythingComesBackUntilItIsDeleted() {
        val files = ScanFiles(folder)
        assertEquals(emptyList(), ScanFiles(File(folder, "missing")).load())
        files.save(scan)
        assertEquals(listOf(scan), files.load())
        files.delete(id)
        files.delete(id)
        assertEquals(emptyList(), files.load())
        assertFailsWith<IllegalArgumentException> { files.delete("../cars") }
    }

    @Test fun damagedFilesAreSetAsideAndNewerOnesStay() {
        val files = ScanFiles(folder)
        files.save(scan)
        val whole = file.readText()
        for (text in listOf("", "{}", whole.dropLast(5), whole.replace("P0301", "P9301"), whole.replace("81076100", "810761"), whole.replace("Stopped", "Unknown"))) {
            file.writeText(text)
            assertEquals(emptyList(), files.load())
            assertFalse(file.exists())
            assertTrue(File(folder, "$id.json.damaged").delete())
        }
        val newer = whole.replace("\"format\":1", "\"format\":2")
        file.writeText(newer)
        assertEquals(emptyList(), files.load())
        assertEquals(newer, file.readText())
    }
}

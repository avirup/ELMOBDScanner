package com.avirup.elmobd.engine

import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.core.FaultKind.*
import kotlin.test.*

class ScanComparisonTest {
    private val none = FaultList(emptyList(), true)
    private fun list(vararg codes: String, complete: Boolean = true) = FaultList(codes.toList(), complete)
    private fun scan(vararg ecus: EcuScan, at: Long = 1, car: String? = "car", end: ScanEnd = ScanEnd.Complete) =
        DiagnosticScan("$at", at, car, "Example", '6', ecus.toList(), end)
    private fun ecu(stored: FaultList? = none, pending: FaultList? = none, permanent: FaultList? = none, readiness: List<Int>? = null, id: String = "7E8") =
        EcuScan(id, buildMap<FaultKind, FaultList> {
            stored?.let { put(Stored, it) }
            pending?.let { put(Pending, it) }
            permanent?.let { put(Permanent, it) }
        }, readiness = readiness)
    private fun List<FoundCode>.names() = map { it.code }

    @Test fun newGoneAndChangedCodes() {
        val result = ScanComparison(scan(ecu(list("P0420", "P0301"), list("P0171"))), scan(ecu(list("P0171", "P0301"), list("P0500"))))
        assertEquals(listOf("P0500"), result.added.names())
        assertEquals(listOf("P0420"), result.gone.names())
        assertEquals(listOf("P0171"), result.moved.map { it.code })
        assertTrue(result.unsure.isEmpty())
        assertFalse(result.same)
    }

    @Test fun aMissingReplyIsNotAClearedFault() {
        for (after in listOf(ecu(stored = null), ecu(list(complete = false)))) {
            val result = ScanComparison(scan(ecu(list("P0420"))), scan(after))
            assertTrue(result.gone.isEmpty())
            assertEquals(listOf("P0420"), result.unsure.names())
            assertEquals(setOf(Stored), result.unread.toSet())
        }
        // Nor does a code that the first scan could not have seen count as new.
        assertEquals(listOf("P0420"), ScanComparison(scan(ecu(stored = null)), scan(ecu(list("P0420")))).unsure.names())
        // An ECU that did not answer at all.
        assertEquals(listOf("P0700"), ScanComparison(scan(ecu(), ecu(list("P0700"), id = "7E9")), scan(ecu())).unsure.names())
    }

    @Test fun missingInBothAndUncertainMovesAreVisible() {
        val partial = scan(ecu(pending = null))
        val result = ScanComparison(partial, partial)
        assertEquals(setOf(Pending), result.unread.toSet())
        assertFalse(result.same)
        val old = scan(ecu(pending = list("P0301")))
        val now = scan(ecu(stored = list("P0301"), pending = null))
        assertEquals(listOf("P0301"), ScanComparison(old, now).unsure.names())
        val broken = scan(ecu(stored = list("P0301", complete = false)))
        assertEquals(listOf("P0301"), ScanComparison(scan(ecu()), broken).unsure.names())
    }

    @Test fun onlyNewEvidenceCountsAsAResult() {
        val empty = EcuScan("7E8", calibrations = setOf("EXAMPLE"))
        assertFalse(scan(empty).hasResult)
        for (ecu in listOf(empty.copy(name = "ECM"), empty.copy(verification = listOf("1234ABCD")),
            empty.copy(freezeCode = "P0301"), empty.copy(monitors = mapOf(1 to List(9) { 1 })))) {
            assertTrue(scan(ecu).hasResult)
            assertEquals(ScanVerdict.Incomplete, scan(ecu).verdict)
        }
    }

    @Test fun lightAndChecks() {
        val before = scan(ecu(readiness = listOf(0x81, 0x07, 0x61, 0x01)))
        val after = scan(ecu(readiness = listOf(0, 0x07, 0x61, 0x20)))
        val result = ScanComparison(before, after)
        assertEquals(true to false, result.light)
        assertEquals(listOf("Catalyst" to true, "Oxygen sensor" to false), result.checks.map { it.name to it.complete })
        assertNull(ScanComparison(before, scan(ecu())).light)
        assertTrue(ScanComparison(after, after).same)
        assertTrue(ScanComparison(after, scan(ecu())).missingChecks)
    }

    @Test fun onlyAFinishedScanOfTheSameCarIsCompared() {
        val first = scan(at = 1)
        val now = scan(at = 9)
        val all = listOf(now, scan(at = 5, car = "other"), scan(at = 4, end = ScanEnd.Stopped), first)
        assertEquals(first, all.before(now))
        assertNull(all.before(scan(at = 9, car = null)))
        assertNull(all.before(first))
    }
}

package com.avirup.elmobd.diagnostics

import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.EcuScan
import com.avirup.elmobd.engine.FaultList
import com.avirup.elmobd.engine.ScanComparison
import com.avirup.elmobd.engine.ScanEnd
import com.avirup.elmobd.engine.ScanState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.latest
import com.avirup.elmobd.ui.emptyCodeMessage
import com.avirup.elmobd.ui.part
import kotlin.test.*

class ScanTextTest {
    private val none = FaultList(emptyList(), true)
    private val clean = EcuScan("7E8", FaultKind.entries.associateWith { none }, readiness = listOf(0, 7, 0x61, 1))
    private val misfire = clean.copy(faults = clean.faults + (FaultKind.Stored to FaultList(listOf("P0301"), true)), readiness = listOf(0x81, 7, 0x61, 1),
        freezeCode = "P0301", freeze = mapOf(12 to listOf(0x1A, 0xF8)))
    private fun scan(ecu: EcuScan, end: ScanEnd = ScanEnd.Complete, at: Long = 5) = DiagnosticScan("$at", at, "car", "Private name", '6', listOf(ecu), end)

    @Test fun pendingAndMissingRepliesAreDistinctFromCompletedChecks() {
        val silent = scan(EcuScan("7E8"), ScanEnd.Lost)
        val running = silent.copy(end = null)
        assertEquals("Pending", checks(running, compact = true))
        assertEquals("No usable reply", checks(silent, compact = true))
        assertTrue("still running" in emptyCodeMessage(running))
        assertTrue("could not confirm" in emptyCodeMessage(silent))
        assertTrue("only" in emptyCodeMessage(scan(clean)))
        assertEquals("5 of 6", checks(scan(clean), compact = true))
        val mixed = scan(clean).copy(ecus = listOf(clean, EcuScan("7E9")))
        assertEquals("5 of 6 · partial", checks(mixed, compact = true))
    }

    @Test fun repeatedCodesOpenDifferentEcuDetails() {
        val codes = scan(misfire).copy(ecus = listOf(misfire, misfire.copy(ecu = "7E9"))).codes
        assertEquals(listOf("P0301 7E8", "P0301 7E9"), codes.map { it.part })
    }

    @Test fun onlyCompleteRepliesSayNoCodes() {
        assertEquals("No fault codes", headline(scan(clean)))
        assertNull(caution(scan(clean)))
        val silent = scan(clean.copy(faults = clean.faults - FaultKind.Permanent))
        assertEquals("No stored fault codes", headline(silent))
        assertEquals("Permanent codes: no usable reply", listNote(silent, FaultKind.Permanent))
        val refused = scan(clean.copy(faults = clean.faults - FaultKind.Permanent, refused = setOf(FaultKind.Permanent)))
        assertEquals("No fault codes", headline(refused))
        assertEquals("Permanent codes: not offered by this car", listNote(refused, FaultKind.Permanent))
        for (scan in listOf(scan(clean, ScanEnd.Stopped), scan(EcuScan("7E8")), scan(clean.copy(faults = clean.faults + (FaultKind.Pending to FaultList(emptyList(), false)))))) {
            assertEquals("Scan incomplete", headline(scan))
            assertNotNull(caution(scan))
        }
        assertEquals("1 fault code", headline(scan(misfire)))
        assertNotNull(caution(scan(misfire, ScanEnd.Lost)))
        assertEquals("Warning light on, but no stored codes", headline(scan(clean.copy(readiness = listOf(0x80, 7, 0x61, 1)))))
    }

    @Test fun changesNeverClaimARepair() {
        val lines = changes(ScanComparison(scan(misfire), scan(clean, at = 9)))
        assertEquals(listOf("– P0301 is no longer reported", "Warning light is now off", NOT_REPAIRED), lines)
        assertEquals(listOf("Nothing changed"), changes(ScanComparison(scan(clean), scan(clean, at = 9))))
        assertEquals("5 of 6 ready", checks(scan(clean)))
        assertEquals("No usable reply", checks(scan(EcuScan("7E8"))))
    }

    @Test fun partialFindingsAndFailedTestsStandOut() {
        assertEquals("1 fault code · Scan incomplete", headline(scan(misfire, ScanEnd.Lost)))
        val missing = scan(clean.copy(faults = clean.faults - FaultKind.Pending))
        assertTrue("Nothing changed" !in report(missing, missing, null))
        val failed = listOf(1, 1, 11, 0, 6, 0, 1, 0, 5)
        assertEquals("1 on-board test failed", testSummary(scan(clean.copy(monitors = mapOf(1 to failed)))))
    }

    @Test fun theLatestScanStaysVisible() {
        val saved = scan(clean)
        val unsaved = scan(misfire, at = 9).copy(carId = null)
        // Without a recognised car, and also after the car was saved.
        assertEquals(unsaved, latest(listOf(unsaved, saved), null))
        assertEquals(unsaved, latest(listOf(unsaved, saved), saved.carId))
        assertEquals(saved, latest(listOf(saved.copy(carId = "another"), saved), saved.carId))
    }

    @Test fun descriptionsAreNeverInvented() {
        assertEquals("Misfire in cylinder 1", describe("P0301"))
        assertEquals("Manufacturer code", describe("P1234"))
        assertEquals("No description in this app", describe("P0FFF"))
    }

    @Test fun theReportLeavesOutTheCarsName() {
        val text = report(scan(misfire, at = 9), scan(clean), Driven(1, 42.0, true))
        for (part in listOf("P0301 · Stored · Misfire in cylinder 1", "+ P0301 is new", "1 trip, 42 km", "Freeze frame of P0301", "Engine speed: 1726 rpm"))
            assertTrue(part in text, part)
        assertFalse("Private name" in text)
    }

    @Test fun aBlockedScanSaysWhy() {
        val ready = ScanState(ready = true)
        assertNotNull(obstacle(ready, TripState(), true, true))
        assertNull(obstacle(ready, TripState(opened = true), true, true))
        assertNull(obstacle(ready, TripState(message = "Cannot open recordings"), true, true))
        assertEquals("Stop recording first.", obstacle(ready, TripState(TripPhase.Recording), true, true))
        assertNotNull(obstacle(ready, TripState(TripPhase.Waiting), true, true))
        assertEquals("The Playground is running. Stop it first.", obstacle(ready, TripState(opened = true, exploring = true), true, true))
        assertEquals("Connect to the car first.", obstacle(ScanState(), TripState(), false, true))
        assertEquals("Discovering car…", obstacle(ScanState(), TripState(opened = true), true, false))
    }

    @Test fun distanceIsUnknownRatherThanZero() {
        assertEquals("1 trip", words(Driven(1, null, false)))
        assertEquals("2 trips, at least 42 km", words(Driven(2, 42.0, false)))
        assertEquals("no recorded trip", words(Driven(0, null, true)))
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.FaultKind
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class DiagnosticSessionTest {
    private class Trips(private val broken: Boolean = false) : TripStore {
        override fun recover(): TripSummary? = if (broken) throw IOException("Broken") else null
        override fun edit(id: String, note: String?): TripSummary? = null
        override fun freeBytes() = 200_000_000L
        override fun begin(header: TripHeader) {}
        override fun append(batches: List<SampleBatch>) {}
        override fun finish(end: TripEnd, durationMs: Long, elapsedMs: Long) {}
        override fun summary(): TripSummary? = null
    }

    private class Scans(private val full: Boolean = false) : ScanStore {
        val saved = mutableListOf<DiagnosticScan>()
        override fun load() = saved.toList()
        override fun save(scan: DiagnosticScan) { if (full) throw IOException("Full") else saved.add(scan) }
        override fun delete(id: String) { saved.removeAll { it.id == id } }
    }

    // A petrol car without codes. It supports engine speed.
    private val healthy = mapOf("0100" to "7E806410000100000", "010C" to "7E804410C1AF8", "0101" to "7E806410100076100",
        "03" to "7E8024300", "07" to "7E8024700", "0A" to "7E8024A00")
    // The light is on, with one stored code and its freeze frame.
    private val faulty = healthy + mapOf("0101" to "7E806410181076100", "03" to "7E80443010301",
        "020200" to "7E8054202000301", "020000" to "7E80742000000100000", "020C00" to "7E805420C001AF8",
        "0600" to "7E806460080000000", "0601" to frames("7E8", listOf(0x46, 1, 1, 0x0B, 0x01, 0xF4, 0, 0, 0x03, 0xE8)),
        "0906" to "7E807490601" + "1234ABCD", "090A" to frames("7E8", listOf(0x49, 0x0A, 1) + "ECM".padEnd(20, '\u0000').map { it.code }))

    private fun TestScope.bench(data: Map<String, String>, scans: ScanStore = Scans(), trips: TripStore = Trips()) = Bench(this, tripStore = trips, scanStore = scans).apply {
        car(adapter, data)
        scanner.connect(transports)
        assertFalse(scanner.diagnostics.start())
        pass(10.seconds)
    }
    private fun Bench.scan(): DiagnosticScan {
        assertTrue(scanner.diagnostics.start())
        pass(20.seconds)
        assertFalse(scanner.diagnostics.state.value.running)
        return assertNotNull(scanner.diagnostics.scans.value).first()
    }

    @Test fun oneScanReadsEverythingAndIsSaved() = runTest {
        val store = Scans()
        with(bench(faulty, store)) {
            adapter.taken()
            val scan = scan()
            assertEquals(ScanEnd.Complete, scan.end)
            assertEquals(ScanVerdict.Codes, scan.verdict)
            assertEquals(listOf(FoundCode("P0301", "7E8", setOf(FaultKind.Stored))), scan.codes)
            val ecu = scan.ecus.single()
            assertEquals(true, scan.light)
            assertEquals("P0301", ecu.freezeCode)
            assertEquals(mapOf(0x0C to listOf(0x1A, 0xF8)), ecu.freeze)
            assertEquals(setOf(1), ecu.monitors.keys)
            assertEquals(listOf("1234ABCD"), ecu.verification)
            assertEquals("ECM", ecu.name)
            assertEquals(listOf(scan), store.saved)
            assertTrue(adapter.received.none { it.startsWith("04") || it.startsWith("08") })
        }
    }

    @Test fun infoAloneIsSaved() = runTest {
        val store = Scans()
        with(bench(faulty.filterKeys { it in setOf("0100", "010C", "090A") }, store)) {
            val scan = scan()
            assertEquals(ScanVerdict.Incomplete, scan.verdict)
            assertEquals("ECM", scan.ecus.single().name)
            assertEquals(listOf(scan), store.saved)
        }
    }

    @Test fun noCodesNeedsACompleteReply() = runTest {
        with(bench(healthy)) {
            assertEquals(ScanVerdict.NoCodes, scan().verdict)
            // The ECU counts none, which answers the question for a car that stays silent.
            adapter.replies.remove("03")
            assertEquals(ScanVerdict.NoCodes, scan().verdict)
            // Many cars have no permanent codes. That is said, and not hidden.
            adapter.replies.remove("0A")
            val scan = scan()
            assertEquals(ScanVerdict.NoCodes, scan.verdict)
            assertEquals(listOf(FaultKind.Permanent), scan.unread)
        }
    }

    @Test fun aMissingOrDamagedListIsNeverNoCodes() = runTest {
        with(bench(healthy)) {
            fun answer(wire: String, text: String) { adapter.replies[wire] = SimulatedAdapter.Answer(text) }
            answer("03", "DATA ERROR")
            assertEquals(ScanVerdict.Incomplete, scan().verdict)
            answer("03", "7E81008430303010171")
            assertEquals(ScanVerdict.Incomplete, scan().verdict)
            answer("03", "7E8024300")
            answer("07", "7E80447010000")
            assertEquals(ScanVerdict.Incomplete, scan().verdict)
            answer("07", "7E80247")
            assertEquals(ScanVerdict.Incomplete, scan().verdict)
            answer("07", "7E8024700")
            // The ECU counts one code but lists none.
            answer("0101", "7E806410101076100")
            assertEquals(ScanVerdict.Incomplete, scan().verdict)
            adapter.replies.remove("0101")
            adapter.replies.remove("03")
            assertEquals(ScanVerdict.Incomplete, scan().verdict)
        }
    }

    @Test fun damagedReadinessCannotReplaceASilentStoredList() = runTest {
        with(bench(healthy - "03" + ("0101" to "7E806410100076100\rBUFFER FULL"))) {
            val result = scan()
            assertNull(result.light)
            assertEquals(ScanVerdict.Incomplete, result.verdict)
        }
    }

    @Test fun startupRecoveryBlocksExclusiveAccess() = runTest {
        val trip = Bench(this, tripStore = Trips()).scanner.trip
        assertFalse(trip.state.value.opened)
        assertFalse(trip.hold())
        testScheduler.runCurrent()
        assertTrue(trip.hold())
        trip.release()
    }

    @Test fun recordingsThatCannotBeOpenedDoNotBlockAScan() = runTest {
        with(bench(faulty, trips = Trips(broken = true))) {
            assertEquals(ScanVerdict.Codes, scan().verdict)
            assertFalse(scanner.trip.reserve())
        }
    }

    @Test fun aScanAndATripExcludeEachOther() = runTest {
        with(bench(faulty)) {
            assertTrue(scanner.diagnostics.start())
            assertFalse(scanner.diagnostics.start())
            assertTrue(scanner.trip.state.value.scanning)
            assertFalse(scanner.trip.reserve())
            pass(20.seconds)
            assertFalse(scanner.trip.state.value.scanning)
            assertTrue(scanner.trip.reserve())
            assertFalse(scanner.diagnostics.start())
            scanner.trip.begin()
            scanner.trip.lost(true)
            assertEquals(TripPhase.Waiting, scanner.trip.state.value.phase)
            assertFalse(scanner.diagnostics.start())
            scanner.trip.stop()
        }
    }

    @Test fun thePlaygroundKeepsTheOthersAway() = runTest {
        with(bench(faulty)) {
            val trip = scanner.trip
            assertTrue(trip.hold(CarUser.Playground))
            assertTrue(trip.state.value.exploring)
            assertFalse(trip.state.value.scanning)
            assertFalse(scanner.diagnostics.start())
            assertFalse(trip.reserve())
            trip.release()
            assertFalse(trip.state.value.exploring)
            assertTrue(trip.reserve())
            assertFalse(trip.hold(CarUser.Playground))
            trip.stop()
            assertTrue(scanner.diagnostics.start())
            assertFalse(trip.hold(CarUser.Playground))
            pass(20.seconds)
            assertTrue(trip.hold(CarUser.Playground))
        }
    }

    @Test fun aStoppedScanIsKeptAsIncomplete() = runTest {
        with(bench(healthy)) {
            assertTrue(scanner.diagnostics.start())
            pass(30.milliseconds)
            scanner.diagnostics.stop()
            pass(2.seconds)
            val scan = assertNotNull(scanner.diagnostics.scans.value).single()
            assertEquals(ScanEnd.Stopped, scan.end)
            assertEquals(ScanVerdict.Incomplete, scan.verdict)
            assertTrue(scanner.trip.reserve())
            scanner.trip.stop()
        }
    }

    @Test fun aCarThatGoesAwayLeavesAnIncompleteScan() = runTest {
        with(bench(healthy)) {
            assertTrue(scanner.diagnostics.start())
            pass(30.milliseconds)
            adapter.car = false
            adapter.replies.clear()
            pass(60.seconds)
            val scan = assertNotNull(scanner.diagnostics.scans.value).single()
            assertNotEquals(ScanEnd.Complete, scan.end)
            assertEquals(ScanVerdict.Incomplete, scan.verdict)
        }
    }

    @Test fun aScanThatCannotBeSavedIsStillShown() = runTest {
        with(bench(faulty, Scans(full = true))) {
            assertEquals(ScanVerdict.Codes, scan().verdict)
            assertNotNull(scanner.diagnostics.state.value.message)
        }
    }
}

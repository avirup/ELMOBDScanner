package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.FoundBlock
import com.avirup.elmobd.vehicles.GuidedTest
import com.avirup.elmobd.vehicles.IdSet
import com.avirup.elmobd.vehicles.SearchEnd
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.TestStep
import java.io.IOException
import java.util.Collections
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PlaygroundSessionTest {
    private class Trips : TripStore {
        override fun recover(): TripSummary? = null
        override fun edit(id: String, note: String?): TripSummary? = null
        override fun freeBytes() = 200_000_000L
        override fun begin(header: TripHeader) {}
        override fun append(batches: List<SampleBatch>) {}
        override fun finish(end: TripEnd, durationMs: Long, elapsedMs: Long) {}
        override fun summary(): TripSummary? = null
    }

    private class Store : PlaygroundStore {
        var bytes = 200_000_000L
        var broken = false
        var header: RecordingHeader? = null
        val batches = mutableListOf<ReplyBatch>()
        val saved = mutableListOf<BlockRecording>()
        fun raw(wire: String) = batches.flatMap { it.replies }.filter { it.request.wire == wire }
        override fun recover() {}
        override fun freeBytes() = bytes
        override fun begin(header: RecordingHeader) { this.header = header }
        override fun append(batches: List<ReplyBatch>) {
            if (broken) throw IOException("Full")
            this.batches += batches
        }
        override fun finish(end: TripEnd, durationMs: Long) {
            if (batches.any { batch -> batch.replies.any { it.outcome == TripOutcome.Value } })
                saved += BlockRecording(checkNotNull(header), durationMs, end, batches.count { it.event == "Gap" }, emptyList())
        }
        override fun list() = saved.reversed()
        override fun read(id: String) = emptyList<RecordedReply>()
        override fun delete(id: String) { saved.removeAll { it.header.id == id } }
    }

    private val first = Block(Protocol.Can11Fast, "7E8", RequestItem(0x21, 1), SimulatedCar.BYTES)
    private val second = Block(Protocol.Can11Fast, "7E8", RequestItem(0x21, 2), 6)

    private class Drive(val bench: Bench, val car: SimulatedCar, val store: Store) {
        val playground get() = bench.scanner.playground
        val state get() = playground.state.value
        val trip get() = bench.scanner.trip
        // What the car was asked, without the adapter's settings.
        fun asked() = bench.adapter.taken().filterNot { it.startsWith("AT") }
        fun record(label: String = "") {
            assertTrue(playground.reserve(label))
            playground.begin()
        }
    }
    private fun drive(body: Drive.() -> Unit) = runTest {
        val store = Store()
        val bench = Bench(this, tripStore = Trips(), playgroundStore = store)
        val car = SimulatedCar { testScheduler.currentTime / 1000.0 }
        bench.car(bench.adapter, SimulatedCar.start)
        bench.adapter.live = car::answer
        bench.scanner.connect(bench.transports)
        bench.pass(10.seconds)
        Drive(bench, car, store).body()
    }

    @Test fun watchingAsksOnlyForTheBlocksAndTheKnownReadings() = drive {
        assertFalse(state.running)
        assertTrue(playground.watch(listOf(first)))
        bench.pass(1.seconds)
        asked()
        bench.pass(20.seconds)
        val asked = asked()
        assertTrue(asked.count { it == "2101" } > 40)
        assertTrue(asked.all { it == "2101" || it.startsWith("01") && it.drop(2).chunked(2).all { pid -> pid in setOf("0C", "0D", "05") } }, "$asked")
        val live = assertNotNull(playground.live.value[first])
        assertEquals(SimulatedCar.BYTES, live.bytes.size)
        assertTrue(live.changed.containsAll(listOf(0, 1, 5, 6, 7)))
        // The road speed and the constant.
        assertTrue(live.changed.none { it == 2 || it == 4 })
        assertTrue(assertNotNull(live.rate) > 1)
        assertNull(store.header)

        playground.leave()
        bench.want(rpm)
        bench.pass(1.seconds)
        asked()
        bench.pass(5.seconds)
        assertTrue(asked().let { all -> all.isNotEmpty() && all.none { it.startsWith("21") } })
        assertTrue(playground.live.value.isEmpty())
    }

    @Test fun aTripAScanAndThePlaygroundExcludeEachOther() = drive {
        val scan = bench.scanner.diagnostics
        assertTrue(playground.watch(listOf(first)))
        assertTrue(trip.state.value.exploring)
        assertFalse(trip.state.value.scanning)
        assertFalse(trip.reserve())
        assertFalse(scan.start())
        playground.leave()
        assertFalse(trip.state.value.exploring)

        assertTrue(trip.reserve())
        assertFalse(playground.watch(listOf(first)))
        assertFalse(playground.reserve(""))
        trip.stop()
        assertTrue(playground.watch(listOf(first)))
        playground.leave()

        assertTrue(scan.start())
        assertTrue(trip.state.value.scanning)
        assertFalse(trip.state.value.exploring)
        assertFalse(playground.watch(listOf(first)))
        bench.pass(20.seconds)
        assertTrue(playground.watch(listOf(first)))
    }

    @Test fun aRecordingHoldsWhatTheCarSaid() = drive {
        playground.watch(listOf(first, second))
        bench.pass(1.seconds)
        record(" Rev ")
        bench.pass(20.seconds)
        assertEquals(PlaygroundPhase.Recording, state.phase)
        playground.stop()
        bench.pass(3.seconds)

        val saved = assertNotNull(playground.recordings.value).single()
        assertEquals("Rev", saved.header.label)
        assertEquals(TripEnd.Stopped, saved.end)
        assertEquals(0, saved.gaps)
        assertTrue(saved.durationMs in 19_000..21_000)
        val bytes = store.raw("2101").map { it.raw }
        assertTrue(bytes.size > 20)
        assertTrue(Collections.indexOfSubList(car.said, bytes) >= 0)
        // Refused is saved as refused, with the ECU's reason.
        assertTrue(store.raw("2102").let { all -> all.isNotEmpty() && all.all { it.outcome == TripOutcome.Refused && it.raw == listOf(0x22) } })
        assertTrue(store.batches.any { batch -> batch.replies.any { it.request.wire == "010C" } })
        assertEquals(store.batches.indices.map { it + 1L }, store.batches.map { it.sequence })
        assertTrue(store.batches.all { it.sentMs in 0..it.receivedMs })
        // The page is still open, so watching goes on.
        assertEquals(PlaygroundPhase.Watching, state.phase)
        playground.delete(saved.header.id)
        bench.pass(1.seconds)
        assertTrue(playground.recordings.value!!.isEmpty())
    }

    @Test fun aRecordingOutlivesItsPage() = drive {
        playground.watch(listOf(first))
        record()
        bench.pass(2.seconds)
        playground.leave()
        // The choice of a running recording stays.
        playground.watch(listOf(second))
        assertEquals(listOf(first), state.blocks)
        playground.leave()
        bench.pass(5.seconds)
        assertTrue(state.recording)
        assertTrue(trip.state.value.exploring)
        playground.stop()
        bench.pass(3.seconds)
        assertFalse(state.running)
        assertEquals(1, store.saved.size)
        assertTrue(trip.reserve())
    }

    @Test fun aShortLossIsAGap() = drive {
        playground.watch(listOf(first))
        record()
        bench.pass(5.seconds)
        bench.adapter.unplug()
        bench.pass(30.seconds)
        assertEquals(PlaygroundPhase.Recording, state.phase)
        assertNull(state.remaining)
        val before = store.raw("2101").size
        bench.pass(5.seconds)
        assertTrue(store.raw("2101").size > before)
        assertEquals(listOf("Gap", "Resumed"), store.batches.mapNotNull { it.event })
        assertEquals(setOf(1, 2), store.batches.map { it.connection }.toSet())
    }

    @Test fun fiveMinutesWithoutTheCarEndIt() = drive {
        playground.watch(listOf(first))
        record()
        bench.pass(10.seconds)
        bench.adapter.refusesConnections = 10_000
        bench.adapter.unplug()
        bench.pass(4.minutes)
        assertEquals(PlaygroundPhase.Waiting, state.phase)
        assertNotNull(state.remaining)
        bench.pass(2.minutes)
        assertFalse(state.running)
        assertFalse(trip.state.value.exploring)
        val saved = store.saved.single()
        assertEquals(TripEnd.Lost, saved.end)
        // The wait is not a part of it.
        assertTrue(saved.durationMs < 15_000)
    }

    @Test fun disconnectingEndsItAndKeepsWhatWasRead() = drive {
        playground.watch(listOf(first))
        record()
        bench.pass(5.seconds)
        bench.scanner.disconnect()
        bench.pass(3.seconds)
        assertFalse(state.running)
        assertFalse(trip.state.value.exploring)
        assertEquals(1, store.saved.size)
    }

    @Test fun aFullPhoneSaysSo() = drive {
        playground.watch(listOf(first))
        store.bytes = 1_000
        record()
        bench.pass(2.seconds)
        assertNotNull(state.message)
        assertNull(store.header)
        assertEquals(PlaygroundPhase.Watching, state.phase)

        store.bytes = 200_000_000
        store.broken = true
        record()
        bench.pass(4.seconds)
        assertNotNull(state.message)
        assertFalse(state.recording)
        playground.leave()
        assertTrue(trip.reserve())
    }

    @Test fun aCarWithoutBlocksStillGivesItsKnownReadings() = drive {
        assertFalse(playground.reserve(""))
        assertTrue(playground.watch(emptyList()))
        bench.pass(1.seconds)
        record()
        bench.pass(20.seconds)
        playground.stop()
        bench.pass(3.seconds)
        assertEquals(1, store.saved.size)
        assertTrue(store.raw("010C").isNotEmpty())
        assertTrue(store.batches.all { batch -> batch.replies.all { it.request.isStandard } })
    }

    private val search = BlockSearch("7E8", 0x21)

    @Test fun theScanFindsBlocksThatNoFileLists() = drive {
        var kept: BlockSearch? = null
        asked()
        assertTrue(playground.scan(listOf(search)) { kept = it; true })
        assertTrue(state.scanning)
        assertFalse(state.recording)
        // Nothing else has the car now.
        assertFalse(trip.reserve())
        assertFalse(playground.watch(listOf(first)))
        assertFalse(playground.reserve(""))
        bench.pass(5.minutes)
        assertFalse(state.running)
        assertNull(state.message)
        val found = assertNotNull(kept)
        assertEquals(listOf(FoundBlock("2101", SimulatedCar.BYTES)), found.blocks)
        // 2102 exists, but was refused.
        assertEquals(IdSet.of(listOf(2)), found.locked)
        assertEquals(254, found.tried.size)
        assertEquals(SearchEnd.Complete, found.end)
        val wires = asked().toSet()
        assertTrue("21FF" in wires && "2180" !in wires && "2181" !in wires)
        assertTrue(wires.all { it.startsWith("21") || it.startsWith("01") }, "$wires")
        assertTrue(trip.reserve())
    }

    @Test fun aStoppedScanGoesOnWhereItWas() = drive {
        var kept = search
        assertTrue(playground.scan(listOf(search)) { kept = it; true })
        bench.pass(5.seconds)
        playground.stop()
        bench.pass(5.seconds)
        assertFalse(state.running)
        assertNotNull(state.message)
        assertNull(kept.end)
        assertTrue(kept.tried.size in 3..200, "${kept.tried.size}")
        assertEquals(1, kept.blocks.size)
        asked()
        assertTrue(playground.scan(listOf(kept)) { kept = it; true })
        bench.pass(5.minutes)
        assertEquals(SearchEnd.Complete, kept.end)
        assertTrue(asked().none { it == "2101" })
        assertEquals(1, kept.blocks.size)
    }

    @Test fun aFullCheckStartsWhereTheDriverWantsIt() = drive {
        var kept = search.copy(tried = IdSet.of(0xF2..0xF4))
        asked()
        assertTrue(playground.scan(listOf(kept), FullCheck(0xF0)) { kept = it; true })
        bench.pass(1.minutes)
        assertFalse(state.running)
        assertEquals((0xF0..0xFF).filter { it !in 0xF2..0xF4 }.map { "21%02X".format(it) }, asked().filter { it.startsWith("21") })
        assertEquals(16, kept.tried.size)
        // The quick search still has the rest to do.
        assertNull(kept.end)
    }

    @Test fun aMovingCarEndsTheScan() = drive {
        bench.adapter.live = { if (it == "010D") "7E803410D0A" else car.answer(it) }
        assertTrue(playground.scan(listOf(search)) { true })
        asked()
        bench.pass(10.seconds)
        assertFalse(state.running)
        assertTrue(assertNotNull(state.message).startsWith("The car moved"))
        assertTrue(asked().none { it.startsWith("21") })
    }

    @Test fun aScanNeedsTheRoadSpeed() = drive {
        bench.adapter.live = { if (it == "010D") null else car.answer(it) }
        assertTrue(playground.scan(listOf(search)) { true })
        asked()
        bench.pass(30.seconds)
        assertFalse(state.running)
        assertTrue(asked().none { it.startsWith("21") })
    }

    @Test fun aLostCarKeepsWhatTheScanFound() = drive {
        var kept: BlockSearch? = null
        assertTrue(playground.scan(listOf(search)) { kept = it; true })
        bench.pass(5.seconds)
        bench.adapter.unplug()
        bench.pass(5.seconds)
        assertFalse(state.scanning)
        assertEquals(1, assertNotNull(kept).blocks.size)
        assertNull(kept?.end)
    }

    @Test fun identityBlocksAreNeverRead() {
        for (item in listOf(RequestItem(0x21, 0x80), RequestItem(0x21, 0x81), RequestItem(0x22, 0xF190)))
            assertFails { Block(Protocol.Can11Fast, "7E8", item, 20) }
        for (service in listOf(0x04, 0x2E, 0x2F, 0x31)) assertFails { Block(Protocol.Can11Fast, "7E8", RequestItem(service, 1), 4) }
    }

    @Test fun aGuidedTestWaitsForTheDriverAndEndsByItself() = drive {
        val switch = TestStep(StepKind.Switch, "highBeam")
        val test = GuidedTest("7f3a-1", Condition.Revving, 1, listOf(switch), emptyList())
        val plan = PlannedRun(test, listOf(first), listOf("on", "off").map { PlannedStep(0, 0, switch, it, 0) }, "on off", 3_000, 1, 1)
        // Its blocks must be the ones that are watched.
        assertTrue(playground.watch(listOf(first, second)))
        assertFalse(playground.reserve("High beam", plan))
        assertTrue(playground.watch(plan.blocks))
        bench.pass(3.seconds)
        assertFalse(playground.confirm())
        assertTrue(playground.reserve("High beam", plan))
        playground.begin()
        bench.pass(30.seconds)
        assertEquals(StepPhase.Asking, state.step?.phase)
        assertFalse(trip.reserve())

        assertTrue(playground.confirm())
        bench.pass(12.seconds)
        assertEquals("off", state.step?.planned?.state)
        assertEquals(StepPhase.Asking, state.step?.phase)
        assertTrue(playground.confirm())
        bench.pass(12.seconds)
        assertNull(state.step)
        assertFalse(state.recording)
        assertEquals("7f3a-1", store.saved.single().header.test)
        val steps = store.batches.flatMap { it.steps }
        assertEquals(listOf("on", "off"), steps.map { it.state })
        assertTrue(steps.all { it.endMs - it.confirmedMs >= 3_000 && it.startMs <= it.confirmedMs })
        playground.leave()
        assertTrue(trip.reserve())
    }
}

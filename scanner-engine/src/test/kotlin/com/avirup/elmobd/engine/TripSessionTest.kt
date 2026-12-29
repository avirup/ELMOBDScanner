package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasuredValue
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest

class TripSessionTest {
    private class Store : TripStore {
        var bytes = 200_000_000L
        var fail = false
        var failSummary = false
        var finishes = 0
        var starts = 0
        var end: TripEnd? = null
        var duration = 0L
        val rows = mutableListOf<SampleBatch>()
        override fun recover(): TripSummary? = null
        override fun edit(id: String, note: String?) = summary()
        override fun freeBytes() = bytes
        var started: TripHeader? = null
        override fun begin(header: TripHeader) {
            starts++
            started = header
        }
        override fun append(batches: List<SampleBatch>) {
            check(!fail)
            rows.addAll(batches)
        }
        override fun finish(end: TripEnd, durationMs: Long, elapsedMs: Long) {
            finishes++
            check(this.end == null)
            this.end = end
            duration = durationMs
        }
        override fun summary(): TripSummary {
            check(!failSummary)
            return TripSummary("Example", 5, duration, checkNotNull(end), emptyMap(), rows.count { it.event == "Gap" })
        }
    }

    private val engine = mapOf("0100" to "7E806410000100000", "010C" to "7E804410C1AF8")

    private fun Bench.start(data: Map<String, String> = engine) {
        car(adapter, data)
        scanner.connect(transports)
        assertFalse(scanner.trip.reserve())
        pass(8.seconds)
        assertTrue(scanner.trip.reserve())
        assertFalse(scanner.trip.reserve())
        scanner.trip.begin()
        pass(2.seconds)
    }

    @Test fun previewCannotStartOrBackfillATrip() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            car(adapter, engine)
            adapter.replies["0902"] = SimulatedAdapter.Answer("NO DATA", 600.milliseconds)
            want(rpm)
            scanner.connect(transports)
            repeat(100) {
                if (number(rpm) == null) pass(20.milliseconds)
            }
            assertNotNull(number(rpm))
            assertFalse(scanner.discovered.value.identity.complete)
            assertFalse(scanner.trip.reserve())
            pass(8.seconds)
            assertTrue(scanner.trip.reserve())
            scanner.trip.stop()
            assertFalse(scanner.trip.state.value.active)
            assertEquals(0, store.starts)
        }
    }

    @Test fun tripKeepsTheCarRecognisedAtStart() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            val serial = "22F18C" to frames("7E8", listOf(0x62, 0xF1, 0x8C) + "EXAMPLE-935".map { it.code })
            car(adapter, engine + serial + ("0902" to vinReply("7E8", CAR_ONE)))
            scanner.connect(transports)
            pass(8.seconds)
            val original = assertNotNull(scanner.currentCar.value)
            car(adapter, engine + serial)
            val late = frames("7E8", listOf(0x62, 0xF1, 0x90) + CAR_TWO.map { it.code })
            adapter.replies["22F190"] = SimulatedAdapter.Answer(late, 2.seconds)
            scanner.connect(transports)
            repeat(200) { if (!scanner.trip.state.value.ready) pass(10.milliseconds) }
            assertEquals(original, scanner.currentCar.value)
            assertFalse(scanner.discovered.value.identity.complete)
            assertTrue(scanner.trip.reserve())
            scanner.trip.begin()
            pass(100.milliseconds)
            assertEquals(original, assertNotNull(store.started).carId)
            scanner.trip.stop()
            pass(500.milliseconds)
            assertFalse(scanner.trip.state.value.active)
            pass(6.seconds)
            val final = assertNotNull(scanner.currentCar.value)
            assertNotEquals(original, final)
            assertEquals(original, assertNotNull(store.started).carId)
            assertNull(scanner.cars.value?.get(original)?.engineSerial)
        }
    }

    @Test fun groupedResultsShareOneSequence() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            start(mapOf("0100" to "7E806410000180000", "010C0D" to "7E806410C1AF80D32"))
            val first = store.rows.first()
            assertEquals(setOf("engine.rpm", "vehicle.speed"), first.samples.map { it.channel.field.id }.toSet())
            assertTrue(first.samples.all { it.value is MeasuredValue.Number })
            scanner.trip.stop()
            pass(1.seconds)
        }
    }

    @Test fun lossAloneEndsPartialWithoutReplies() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            start()
            adapter.refusesConnections = 100
            adapter.unplug()
            pass(299.seconds)
            assertTrue(scanner.trip.state.value.active)
            pass(1.seconds)
            assertEquals(TripEnd.Lost, store.end)
            assertEquals(store.rows.single { it.event == "Gap" }.receivedMs, store.duration)
        }
    }

    @Test fun firstRpmControlsOneDeadline() {
        val timer = TripTimer()
        timer.rpm("7E9", 0.0, 0)
        timer.lost(180_000)
        timer.rpm("7E8", 900.0, 200_000)
        timer.rpm("7E9", 0.0, 250_000)
        assertEquals(1000L, timer.remaining(299_000))
        assertEquals(TripEnd.EngineOff, timer.reason)
        timer.rpm("7E9", 700.0, 299_000)
        assertNull(timer.remaining(300_000))
        timer.lost(310_000)
        assertEquals(TripEnd.Lost, timer.reason)
        assertEquals(0L, timer.remaining(610_000))
    }

    @Test fun displayAndRecorderSharePollsAndStopDrainsOnce() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            scanner.want(setOf(rpm.copy(ecu = null)))
            start()
            // The screen's pace wins over the slower one of the trip.
            val demand = PollingDemand.of(scanner.capabilities.value, Wanted(setOf(rpm)), true)
            assertEquals(400.milliseconds, demand.values.single().every)
            assertNotNull(number(rpm.copy(ecu = null)))
            scanner.want(emptySet())
            pass(2100.milliseconds)
            assertTrue(scanner.readings.value.isEmpty())
            scanner.trip.stop()
            scanner.trip.stop()
            pass(1.seconds)
            assertEquals(1, store.starts)
            assertEquals(TripEnd.Stopped, store.end)
            assertTrue(store.rows.size in 7..9)
            assertEquals((1L..store.rows.size.toLong()).toList(), store.rows.map { it.sequence })
            for (batch in store.rows) {
                assertTrue(batch.sentMs >= 0 && batch.receivedMs >= batch.sentMs)
                assertEquals(MeasuredValue.Number(1726.0), batch.samples.single().value)
            }
        }
    }

    @Test fun zeroThenLossExcludesFinalWaitAndKeepsBothEcus() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            start(mapOf("0100" to "7E806410000100000\r7E906410000100000",
                "010C" to "7E904410C0000\r7E804410C1AF8"))
            val first = store.rows.first()
            assertEquals(listOf("7E9", "7E8"), first.samples.map { it.channel.ecu })
            adapter.refusesConnections = 100
            adapter.unplug()
            pass(297.seconds)
            assertTrue(scanner.trip.state.value.active)
            pass(2.seconds)
            assertEquals(TripEnd.EngineOff, store.end)
            assertEquals(first.receivedMs, store.duration)
            assertEquals(1, store.rows.count { it.event == "Gap" })
        }
    }

    @Test fun retryBeyondThreeResumesEvenWhenVinIsMissing() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            start(engine + ("0902" to vinReply("7E8", CAR_ONE)))
            adapter.refusesConnections = 3
            replug(engine)
            assertEquals(TripPhase.Waiting, scanner.trip.state.value.phase)
            pass(20.seconds)
            assertEquals(TripPhase.Recording, scanner.trip.state.value.phase)
            assertEquals(1, store.starts)
            assertEquals(listOf("Gap", "Resumed"), store.rows.mapNotNull { it.event })
            assertTrue(store.rows.any { it.connection == 2 && it.samples.isNotEmpty() })
            assertNull(scanner.trip.state.value.remaining)
            scanner.trip.stop()
            pass(1.seconds)
        }
    }

    @Test fun aReconnectResumesTheTripWithoutAskingAgain() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            val same = engine + ("0902" to vinReply("7E8", CAR_ONE))
            start(same)
            replug(same)
            assertTrue(store.rows.any { it.connection == 2 && it.samples.isNotEmpty() })
            assertFalse(adapter.received.any { it.startsWith("09") })
            scanner.trip.stop()
            pass(1.seconds)
            assertEquals(TripEnd.Stopped, store.end)
        }
    }

    @Test fun lowSpaceBlocksOpeningAndStopsAnOpenTrip() = runTest {
        val store = Store().apply { bytes = 99_999_999 }
        with(Bench(this, tripStore = store)) {
            start()
            assertEquals(0, store.starts)
            store.bytes = 100_000_000
            assertTrue(scanner.trip.reserve())
            scanner.trip.begin()
            pass(2.seconds)
            store.bytes = 50_000_000
            pass(2.seconds)
            assertEquals(TripEnd.Space, store.end)
        }
    }

    @Test fun failedSummaryDoesNotFinishTwice() = runTest {
        val store = Store().apply { failSummary = true }
        with(Bench(this, tripStore = store)) {
            start()
            scanner.trip.stop()
            pass(1.seconds)
            assertEquals(1, store.finishes)
            assertEquals(TripEnd.Stopped, store.end)
            assertEquals(TripPhase.Idle, scanner.trip.state.value.phase)
            assertTrue(scanner.trip.state.value.message.orEmpty().contains("summary unavailable"))
        }
    }

    @Test fun failedAppendReportsCheckpoint() = runTest {
        val store = Store()
        with(Bench(this, tripStore = store)) {
            start()
            store.fail = true
            pass(2.seconds)
            assertEquals(TripEnd.Failed, store.end)
            assertTrue(scanner.trip.state.value.message.orEmpty().endsWith(store.rows.last().sequence.toString()))
        }
    }
}

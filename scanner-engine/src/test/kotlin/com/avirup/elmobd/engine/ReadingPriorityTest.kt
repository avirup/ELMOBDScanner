package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// The schedule alone, against adapters of different speed. A real one decides whether the numbers are right.
class ReadingPriorityTest {
    private val car = VehicleScope()
    private fun page(bits: String) = CapabilityResolver().resolve(DiscoveryResult(car).with(Protocol.Can11Fast, 0,
        ObdDecoder.readings(Protocol.Can11Fast.decode(listOf("7E8064100$bits")), mapOf(0 to 4)), 1, null))
    // Everything of the first page. No car has eight sensors and both lists of them, so this is the worst case.
    private val all = page("FFFFFFFE")
    // Four cylinders with two oxygen sensors.
    private val ordinary = page("BE7FB812")
    private val dashboard = listOf("engine.rpm", "vehicle.speed", "intake.map", "intake.throttle", "engine.load", "engine.coolant")
    private fun keys(ids: List<String>) = ids.map { ValueKey("7E8", it) }.toSet()

    // When each request leaves, by PID.
    private fun run(request: Duration, can: Boolean, recording: Boolean, shown: List<String> = dashboard,
                    car: List<Capability> = all): Map<String, List<Duration>> {
        val schedule = LiveSchedule()
        schedule.want(this.car, PollingDemand.of(car, Wanted(keys(shown)), recording))
        val asked = mutableMapOf<String, MutableList<Duration>>()
        var now = Duration.ZERO
        while (now < 300.seconds) {
            when (val next = schedule.next(now, can)) {
                is LiveSchedule.Wait -> now += maxOf(next.duration, 1.milliseconds)
                is LiveSchedule.Plan -> {
                    for (poll in next.polls) for (wish in poll.wishes)
                        asked.getOrPut(wish.capability.measurement.id) { mutableListOf() } += now
                    now += request
                }
            }
        }
        return asked
    }
    private fun Map<String, List<Duration>>.gaps(id: String) = getValue(id).zipWithNext { a, b -> b - a }
    private fun Map<String, List<Duration>>.pace(id: String) = gaps(id).let { list -> list.reduce(Duration::plus) / list.size }

    @Test fun aGoodAdapterReachesEveryPace() {
        val asked = run(180.milliseconds, can = true, recording = false)
        for (id in dashboard) assertTrue(asked.pace(id) <= ReadingPriority.of(id).every * 1.3, "$id ${asked.pace(id)}")
    }

    @Test fun aSlowAdapterKeepsTheImportantValuesQuick() {
        for (request in listOf(170.milliseconds, 400.milliseconds, 700.milliseconds)) for (recording in listOf(false, true)) {
            val asked = run(request, can = false, recording)
            val paces = listOf("engine.rpm", "intake.map", "engine.load", "engine.coolant").map { asked.pace(it) }
            assertEquals(paces.sorted(), paces, "$request $recording")
            assertTrue(paces[0] <= request * 5, "$request $recording $paces")
            // Never the long stall that a first round of everything would cause.
            for (id in listOf("engine.rpm", "vehicle.speed"))
                assertTrue(asked.gaps(id).max() <= request * 8, "$request $recording ${asked.gaps(id).max()}")
        }
    }

    // Shown or recorded, whatever the adapter.
    @Test fun nothingIsLeftOut() {
        for (request in listOf(180.milliseconds, 400.milliseconds, 700.milliseconds)) for (can in listOf(false, true)) {
            val shown = run(request, can, recording = false)
            assertEquals(dashboard.toSet(), shown.keys)
            for ((every, first) in listOf(ordinary to 90.seconds, all to 120.seconds)) {
                val recorded = run(request, can, recording = true, car = every)
                assertEquals(every.map { it.measurement.id }.toSet(), recorded.keys)
                assertTrue(recorded.values.all { it.first() < first }, "$request $can")
            }
        }
    }

    // The Playground, on an adapter with about six requests a second.
    @Test fun blocksShareTheAdapterWithTheKnownReadings() {
        for ((count, pace) in listOf(1 to 2.5, 5 to 0.7)) {
            val schedule = LiveSchedule()
            val blocks = (1..count).map { Block(Protocol.Can11Fast, "7E8", RequestItem(0x21, it), 38) }
            schedule.want(car, PollingDemand.known(all, "7E8"), blocks = blocks.associateWith { PollingDemand.block })
            val asked = mutableMapOf<String, Int>()
            var now = Duration.ZERO
            while (now < 60.seconds) when (val next = schedule.next(now, true)) {
                is LiveSchedule.Wait -> now += maxOf(next.duration, 1.milliseconds)
                is LiveSchedule.Plan -> {
                    for (poll in next.polls) asked.merge(poll.request.wire, 1, Int::plus)
                    now += 170.milliseconds
                }
            }
            for (wire in blocks.map { it.request.wire } + "010C" + "010D")
                assertTrue(asked.getValue(wire) >= pace * 60, "$count $wire ${asked[wire]}")
            // The slow ones are asked too.
            assertTrue(asked.getValue("0105") >= 2)
        }
    }

    // With the screen off, a trip still needs the two speeds first.
    @Test fun aTripWithoutAScreenKeepsItsPace() {
        val asked = run(180.milliseconds, can = true, recording = true, shown = emptyList())
        assertTrue(asked.pace("engine.rpm") <= 1.2.seconds)
        assertTrue(asked.pace("engine.coolant") in 5.seconds..12.seconds, "${asked.pace("engine.coolant")}")
    }

    // Otherwise the graph of a saved trip would show breaks that never happened.
    @Test fun theNormalPaceOfATripNeverBreaksItsGraph() {
        for (request in listOf(180.milliseconds, 400.milliseconds, 700.milliseconds)) for (can in listOf(false, true)) {
            val asked = run(request, can, recording = true, shown = emptyList())
            for (id in asked.keys.filter { asked.getValue(it).size > 1 })
                assertTrue(asked.gaps(id).max() <= tripBreak(id, true, asked.gaps(id)), "$id $request $can ${asked.gaps(id).max()}")
        }
        assertEquals(5.seconds, tripBreak("vehicle.speed", true, emptyList()))
        assertEquals(12.seconds, tripBreak("some.model.value", false, emptyList()))
    }

    @Test fun aLargeValueMovesUpOneLevel() {
        assertEquals(4, ReadingPriority.of("engine.coolant").level)
        assertEquals(ReadingPriority.of("engine.load"), ReadingPriority.of("engine.coolant", large = true))
        assertEquals(ReadingPriority.of("engine.rpm"), ReadingPriority.of("engine.rpm", large = true))
        // Nobody listed it, so it is an ordinary one.
        assertEquals(ReadingPriority.of("engine.coolant"), ReadingPriority.of("test.unknown"))
        val wanted = Wanted(large = ValueKey("7E8", "engine.coolant"))
        assertEquals(1.seconds, PollingDemand.of(all, wanted, false).values.single().every)
    }

    // A value that is shown and recorded gets the quicker of both paces.
    @Test fun aTripNeverSlowsDownBecauseAValueIsShown() {
        val runtime = ValueKey("7E8", "engine.runtime")
        val both = PollingDemand.of(all, Wanted(setOf(runtime)), true).entries.single { it.key.key == runtime }.value
        assertEquals(Urgency(5, 10.seconds, 30.seconds), both)
    }
}

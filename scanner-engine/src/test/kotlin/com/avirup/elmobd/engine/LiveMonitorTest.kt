package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.VehicleFileReader
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LiveMonitorTest {
    private val car = VehicleScope()
    // Answers alone and together, as a real ECU does.
    private val alone = arrayOf("0104" to "7E803410480", "0105" to "7E803410564", "010C" to "7E804410C1AF8", "010D" to "7E803410D32")
    private val together = "01040C0D" to "7E810084104800C1AF8\r7E8210D32"

    private val file = VehicleFileReader().read("""
        {"format": 3, "id": "example.car", "version": 1, "name": "Example", "source": "Test", "licence": "None",
         "protocol": "6", "ecus": [{"address": "7E8", "reads": [{"request": "2101", "bytes": 2, "values": [
             {"id": "engine.idleTarget", "name": "Idle", "width": 8, "factor": 10, "unit": "rpm", "confirmed": false},
             {"id": "engine.other", "name": "Other", "bit": 8, "width": 8, "unit": "x", "confirmed": false}]}]}]}""")

    // 04, 05, 0C and 0D on the first ECU, 0C also on the second.
    private fun capabilities(protocol: Protocol = Protocol.Can11Fast, vararg lines: String = arrayOf("7E806410018180000", "7E906410000100000")) =
        CapabilityResolver().resolve(DiscoveryResult(car).with(protocol, 0,
            ObdDecoder.readings(protocol.decode(lines.toList()), mapOf(0 to 4)), 1, null), file)
    private fun List<Capability>.of(id: String, ecu: String = "7E8") = single { it.measurement.id == id && it.ecu == ecu }
    private fun LiveMonitor.reading(id: String, ecu: String = "7E8") = readings.value.getValue(ValueKey(ecu, id))
    private fun LiveMonitor.number(id: String, ecu: String = "7E8") =
        assertIs<MeasuredValue.Number>(assertIs<Evidence.Known<MeasuredValue>>(reading(id, ecu).sample).value).value
    private fun LiveMonitor.want(every: Duration, vararg ids: String) = want(capabilities().let { all -> ids.associate { all.of(it) to every } })

    private inner class Run(val scope: TestScope, val adapter: SimulatedAdapter, val session: ScannerSession, val monitor: LiveMonitor, val job: Job) {
        fun pass(time: Duration) { scope.advanceTimeBy(time); scope.runCurrent() }
        fun asked(wire: String) = adapter.received.count { it == wire }
    }
    private suspend fun TestScope.start(vararg replies: Pair<String, String>): Run {
        val adapter = adapter(*replies)
        val session = ScannerSession(executor(adapter), slot = VehicleSlot(car)).also { backgroundScope.launch { it.run() } }
        session.findCar()
        adapter.taken()
        val monitor = LiveMonitor(session, testTimeSource) { 77 }
        return Run(this, adapter, session, monitor, backgroundScope.launch { monitor.run() }).also { runCurrent() }
    }

    @Test fun readsAtTheWantedPaceAndKeepsTimeAndSource() = runTest {
        val run = start(*alone)
        assertEquals(emptyMap(), run.monitor.readings.value)
        run.monitor.want(1.seconds, "engine.rpm")
        assertSame(Evidence.NotAsked, run.monitor.reading("engine.rpm").sample)
        run.pass(4500.milliseconds)
        assertEquals(1726.0, run.monitor.number("engine.rpm"))
        assertEquals(Origin(Fact.Live(car, "7E8", "engine.rpm"), Source.Connection, 77, run.session.firmware),
            run.monitor.reading("engine.rpm").sample.origin)
        assertFalse(run.monitor.reading("engine.rpm").stale)
        assertEquals(5, run.asked("010C"))
        // Nothing is wanted, so nothing is sent.
        run.monitor.want(emptyMap())
        run.adapter.taken()
        run.pass(5.seconds)
        assertEquals(emptyList(), run.adapter.taken())
        assertEquals(emptyMap(), run.monitor.readings.value)
    }

    @Test fun readsUpToThreeTogether() = runTest {
        val run = start(*alone, together)
        run.monitor.want(1.seconds, "engine.load", "engine.rpm", "vehicle.speed", "engine.coolant")
        run.pass(900.milliseconds)
        assertEquals(listOf("01040C0D", "0105"), run.adapter.taken())
        assertEquals(50.0, run.monitor.number("vehicle.speed"))
        assertEquals(60.0, run.monitor.number("engine.coolant"))
    }

    @Test fun oldCarsAreAskedOneByOne() = runTest {
        val line = { body: String -> "48 6B 10 $body".let { it + " %02X".format(it.split(' ').sumOf { b -> b.toInt(16) } and 255) } }
        val run = start("0100" to line("41 00 00 18 00 00"), "ATDPN" to "A3", "010C" to line("41 0C 1A F8"), "010D" to line("41 0D 32"))
        val all = capabilities(Protocol.Iso9141, line("41 00 00 18 00 00"))
        run.monitor.want(all.associateWith { 1.seconds })
        run.pass(900.milliseconds)
        assertEquals(listOf("010C", "010D"), run.adapter.taken())
        assertEquals(50.0, run.monitor.number("vehicle.speed", "10"))
    }

    @Test fun groupsEndAfterTwoFailures() = runTest {
        val run = start(*alone)
        run.monitor.want(1.seconds, "engine.load", "engine.rpm", "vehicle.speed")
        run.pass(10.seconds)
        assertEquals(2, run.adapter.received.count { it.length > 4 }, "${run.adapter.received}")
        for (id in listOf("engine.load", "engine.rpm", "vehicle.speed")) {
            run.monitor.number(id)
            assertEquals(Pace.Normal, run.monitor.reading(id).pace)
            assertFalse(run.monitor.reading(id).stale)
        }
    }

    // One reading that this ECU leaves out must not cost the others their group.
    @Test fun aReadingMissingFromGroupsIsAskedAlone() = runTest {
        val run = start(*alone, "01040C0D" to "7E8064104800C1AF8", "01040C" to "7E8064104800C1AF8")
        run.monitor.want(1.seconds, "engine.load", "engine.rpm", "vehicle.speed")
        run.pass(6.seconds)
        run.adapter.taken()
        run.pass(1.seconds)
        assertEquals(setOf("01040C", "010D"), run.adapter.taken().toSet())
        assertEquals(50.0, run.monitor.number("vehicle.speed"))
    }

    // With the ignition off nothing answers. That says nothing about groups.
    @Test fun silenceDoesNotEndGroups() = runTest {
        val run = start(*alone, together)
        run.monitor.want(1.seconds, "engine.load", "engine.rpm", "vehicle.speed")
        val good = run.adapter.replies.toMap()
        repeat(3) {
            run.pass(3.seconds)
            for (wire in good.keys + "0100") if (wire.startsWith("01")) run.adapter.replies[wire] = SimulatedAdapter.Answer("NO DATA")
            run.pass(30.seconds)
            assertIs<CarState.Quiet>(run.session.car.value)
            assertEquals(Pace.Slow, run.monitor.reading("engine.rpm").pace)
            assertTrue(run.monitor.reading("engine.rpm").stale)
            assertEquals(1726.0, run.monitor.number("engine.rpm"))
            run.adapter.replies.clear()
            run.adapter.replies += good
            run.pass(12.seconds)
            assertFalse(run.monitor.reading("engine.rpm").stale)
        }
        run.adapter.taken()
        run.pass(2.seconds)
        assertEquals(setOf("01040C0D"), run.adapter.taken().toSet())
    }

    @Test fun aSilentReadingIsAskedSeldomAndComesBack() = runTest {
        val run = start(*alone, "010D" to "NO DATA")
        run.monitor.want(1.seconds, "vehicle.speed")
        run.pass(2.seconds + 500.milliseconds)
        assertEquals(Pace.Slow, run.monitor.reading("vehicle.speed").pace)
        assertIs<Evidence.NotAnswered>(run.monitor.reading("vehicle.speed").sample)
        assertEquals(3, run.asked("010D"))
        run.pass(9.seconds)
        assertEquals(3, run.asked("010D"))
        run.adapter.replies["010D"] = SimulatedAdapter.Answer("7E803410D32")
        run.pass(2.seconds)
        assertEquals(Pace.Normal, run.monitor.reading("vehicle.speed").pace)
        assertEquals(50.0, run.monitor.number("vehicle.speed"))
    }

    @Test fun aPermanentRefusalStopsOnlyThatReading() = runTest {
        val run = start(*alone, "010D" to "7E8037F0112", "0105" to "7E8037F0122")
        run.monitor.want(1.seconds, "vehicle.speed", "engine.coolant")
        run.pass(20.seconds)
        assertEquals(Pace.Stopped, run.monitor.reading("vehicle.speed").pace)
        assertEquals(1, run.asked("010D"))
        assertEquals(Pace.Slow, run.monitor.reading("engine.coolant").pace)
        assertEquals(0x22, assertIs<Evidence.NotAnswered>(run.monitor.reading("engine.coolant").sample).refusal)
    }

    @Test fun aValueTurnsStaleWhileNothingArrives() = runTest {
        val run = start(*alone)
        run.monitor.want(1.seconds, "engine.rpm")
        run.pass(500.milliseconds)
        run.adapter.replies["010C"] = SimulatedAdapter.Answer("7E804410C0000", 7.seconds)
        run.pass(2.seconds)
        assertFalse(run.monitor.reading("engine.rpm").stale)
        run.pass(1500.milliseconds)
        assertTrue(run.monitor.reading("engine.rpm").stale)
        assertEquals(1726.0, run.monitor.number("engine.rpm"))
        run.pass(6.seconds)
        // Zero is a value like any other.
        assertEquals(0.0, run.monitor.number("engine.rpm"))
        assertFalse(run.monitor.reading("engine.rpm").stale)
    }

    @Test fun aSlowReadingIsNotCalledStaleTooEarly() = runTest {
        val run = start(*alone)
        run.monitor.want(10.seconds, "engine.coolant")
        run.pass(9.seconds)
        assertFalse(run.monitor.reading("engine.coolant").stale)
    }

    @Test fun aSlowAdapterSlowsEverythingEvenly() = runTest {
        val run = start(*alone, "010C" to "NO DATA", "010D" to "NO DATA")
        for ((wire, text) in alone) run.adapter.replies[wire] = SimulatedAdapter.Answer(text, 2.seconds)
        run.adapter.replies["010C0D"] = SimulatedAdapter.Answer("NO DATA", 2.seconds)
        val all = capabilities()
        run.monitor.want(mapOf(all.of("engine.rpm") to 1.seconds, all.of("vehicle.speed") to 3.seconds))
        run.pass(60.seconds)
        val fast = run.asked("010C"); val slow = run.asked("010D")
        assertTrue(slow >= 6 && fast > slow * 1.5, "$fast $slow")
    }

    // One at a time, as on an old car. The two speeds take turns first, and the rest still gets through.
    @Test fun aSlowAdapterStarvesNothingDuringATrip() {
        val all = capabilities()
        val shown = listOf("engine.rpm", "vehicle.speed", "engine.load").map { all.of(it) }
        for ((request, least) in listOf(250.milliseconds to 50, 500.milliseconds to 25)) {
            val schedule = LiveSchedule()
            schedule.want(car, shown.associateWith { 500.milliseconds } + (all.of("engine.coolant") to 2.seconds),
                shown.map { it.key }.toSet(), recording = true)
            val asked = mutableMapOf<String, Int>()
            var now = Duration.ZERO
            while (now < 60.seconds) {
                val plan = schedule.next(now, can = false) as? LiveSchedule.Plan
                for (poll in plan?.polls.orEmpty()) for (wish in poll.wishes) asked.merge(wish.capability.measurement.id, 1, Int::plus)
                now += request
            }
            for (one in shown) assertTrue(asked.getValue(one.measurement.id) >= least, "$request: $asked")
            assertTrue(asked.getValue("engine.coolant") >= 5, "$request: $asked")
        }
    }

    @Test fun oneReplyServesEveryEcuThatIsWanted() = runTest {
        val run = start("010C" to "7E804410C1AF8\r7E904410C0FA0")
        val all = capabilities()
        run.monitor.want(mapOf(all.of("engine.rpm") to 1.seconds, all.of("engine.rpm", "7E9") to 1.seconds))
        run.pass(900.milliseconds)
        assertEquals(1, run.asked("010C"))
        assertEquals(1726.0, run.monitor.number("engine.rpm"))
        assertEquals(1000.0, run.monitor.number("engine.rpm", "7E9"))
        // Only the ECU that falls silent is slowed down.
        run.adapter.replies["010C"] = SimulatedAdapter.Answer("7E804410C1AF8")
        run.pass(5.seconds)
        assertEquals(Pace.Slow, run.monitor.reading("engine.rpm", "7E9").pace)
        assertEquals(Pace.Normal, run.monitor.reading("engine.rpm").pace)
    }

    @Test fun manufacturerValuesComeFromOneRequest() = runTest {
        val run = start(*alone, "2101" to "7E80461015407")
        run.monitor.want(1.seconds, "engine.idleTarget", "engine.other", "engine.rpm")
        run.pass(900.milliseconds)
        assertEquals(listOf("ATSH7E0", "2101", "ATSH7DF", "010C"), run.adapter.taken())
        assertEquals(840.0, run.monitor.number("engine.idleTarget"))
        assertEquals(7.0, run.monitor.number("engine.other"))
        assertFalse(run.monitor.reading("engine.other").capability.confirmed)
    }

    @Test fun aLateResponderCanBeAddressedAfterItIsHeard() = runTest {
        val run = start("0100" to "7E906410000100000", "ATDPN" to "A6", "2101" to "7E80461015407",
            "0120" to "7E806412000000000")
        run.monitor.want(1.seconds, "engine.idleTarget")
        run.pass(500.milliseconds)
        assertEquals(0, run.asked("2101"))
        assertEquals(Pace.Normal, run.monitor.reading("engine.idleTarget").pace)
        run.session.ask(ObdCommands.supportPage(0x20), Lane.Discovery)
        run.pass(1.seconds)
        assertEquals(840.0, run.monitor.number("engine.idleTarget"))
    }

    @Test fun anAdapterThatCannotAddressStopsOnlyThoseReadings() = runTest {
        val run = start(*alone, "ATSH7E0" to "?")
        run.monitor.want(1.seconds, "engine.idleTarget", "engine.rpm")
        run.pass(5.seconds)
        assertEquals(Pace.Stopped, run.monitor.reading("engine.idleTarget").pace)
        assertEquals(1726.0, run.monitor.number("engine.rpm"))
        assertEquals(0, run.asked("2101"))
    }

    @Test fun changingWishesKeepsWhatIsStillWanted() = runTest {
        val run = start(*alone)
        run.monitor.want(5.seconds, "engine.rpm")
        run.pass(500.milliseconds)
        val sample = run.monitor.reading("engine.rpm").sample
        run.monitor.want(5.seconds, "engine.rpm", "vehicle.speed")
        assertSame(sample, run.monitor.reading("engine.rpm").sample)
        run.pass(500.milliseconds)
        assertEquals(listOf("010C", "010D"), run.adapter.taken())
        val twice = capabilities().of("engine.rpm")
        assertFailsWith<IllegalArgumentException> { run.monitor.want(mapOf(twice to 1.seconds, capabilities().of("engine.rpm") to 1.seconds)) }
    }

    @Test fun aLostLinkClearsTheValues() = runTest {
        val run = start(*alone)
        run.monitor.want(60.seconds, "engine.rpm")
        run.pass(500.milliseconds)
        run.monitor.number("engine.rpm")
        run.adapter.unplug()
        runCurrent()
        assertTrue(run.job.isCompleted)
        assertSame(Evidence.NotAsked, run.monitor.reading("engine.rpm").sample)
        assertFalse(run.monitor.reading("engine.rpm").stale)
    }

    @Test fun aLostCarIsNotAskedUntilItIsFoundAgain() = runTest {
        val run = start(*alone)
        run.monitor.want(1.seconds, "engine.rpm")
        run.pass(500.milliseconds)
        run.adapter.replies["010C"] = SimulatedAdapter.Answer("UNABLE TO CONNECT")
        run.pass(3.seconds)
        assertIs<CarState.Silent>(run.session.car.value)
        run.adapter.taken()
        run.pass(60.seconds)
        assertEquals(emptyList(), run.adapter.taken())
        assertTrue(run.monitor.reading("engine.rpm").stale)
        run.adapter.replies["010C"] = SimulatedAdapter.Answer("7E804410C0FA0")
        run.session.findCar()
        run.pass(12.seconds)
        assertEquals(1000.0, run.monitor.number("engine.rpm"))
    }

    @Test fun aRestartIsSurvived() = runTest {
        val run = start(*alone, "010C" to "ELM327 v1.5")
        run.monitor.want(1.seconds, "engine.rpm")
        run.pass(100.milliseconds)
        run.adapter.replies["010C"] = SimulatedAdapter.Answer("7E804410C1AF8")
        run.pass(6.seconds)
        assertEquals(1726.0, run.monitor.number("engine.rpm"))
    }

    @Test fun aWideManufacturerItemIsPolledWithoutTreatingItAsAPid() = runTest {
        val run = start("220102" to "7E80462010255")
        val model = VehicleFileReader().read("""
            {"format":3,"id":"test.wide","version":1,"name":"Test","source":"Test","licence":"Test",
             "protocol":"6","ecus":[{"address":"7E8","reads":[{"request":"220102","bytes":1,"values":[
             {"id":"test.wide","name":"Wide","width":8,"unit":"x","confirmed":false}]}]}]}
        """)
        val protocol = Protocol.Can11Fast
        val page = ObdDecoder.readings(protocol.decode(listOf("7E806410000000000")), mapOf(0 to 4))
        val found = DiscoveryResult(car).with(protocol, 0, page, 1, null)
        val wide = CapabilityResolver().resolve(found, model).single()
        run.monitor.want(mapOf(wide to 1.seconds))
        run.pass(500.milliseconds)
        assertEquals(85.0, run.monitor.number("test.wide"))
        assertEquals(listOf("ATSH7E0", "220102"), run.adapter.taken())
    }

    @Test fun permanentRefusalsSurviveRemovingAndRestoringAWish() = runTest {
        val run = start("010D" to "7E8037F0131")
        run.monitor.want(1.seconds, "vehicle.speed")
        run.pass(500.milliseconds)
        run.monitor.want(emptyMap())
        run.monitor.want(1.seconds, "vehicle.speed")
        run.pass(2.seconds)
        assertEquals(1, run.asked("010D"))
        assertEquals(Pace.Stopped, run.monitor.reading("vehicle.speed").pace)
    }

    @Test fun aMonitorCannotBorrowAnotherVehiclesCapabilities() = runTest {
        val run = start()
        val other = LiveMonitor(ScannerSession(executor(adapter())), testTimeSource)
        assertFailsWith<IllegalArgumentException> { other.want(1.seconds, "engine.idleTarget") }
        assertFailsWith<IllegalStateException> { run.monitor.run() }
    }

    @Test fun everyMemberOfAFailedGroupIsRetriedAlone() = runTest {
        val run = start(*alone, "01040C0D" to "7E8037F0112")
        run.monitor.want(1.seconds, "engine.load", "engine.rpm", "vehicle.speed")
        run.pass(30.milliseconds)
        assertTrue(run.monitor.readings.value.values.all { it.sample === Evidence.NotAsked })
        run.pass(470.milliseconds)
        assertEquals(listOf("01040C0D", "0104", "010C", "010D"), run.adapter.taken())
    }

    // A cheap adapter can fail on one request every time.
    @Test fun aReadingThatRestartsTheAdapterDoesNotBlockTheOthers() = runTest {
        val run = start(*alone, "010D" to "ELM327 v1.5")
        run.monitor.want(1.seconds, "engine.rpm", "vehicle.speed")
        run.pass(60.seconds)
        assertEquals(1726.0, run.monitor.number("engine.rpm"))
        assertFalse(run.monitor.reading("engine.rpm").stale)
        assertEquals(Pace.Slow, run.monitor.reading("vehicle.speed").pace)
        assertIs<Evidence.NotAnswered>(run.monitor.reading("vehicle.speed").sample)
        assertTrue(run.asked("010D") < 10, "${run.asked("010D")}")
    }

    @Test fun aGroupThatRestartsTheAdapterIsTriedTwice() = runTest {
        val run = start(*alone, "010C0D" to "ELM327 v1.5")
        run.monitor.want(1.seconds, "engine.rpm", "vehicle.speed")
        run.pass(60.seconds)
        assertEquals(2, run.asked("010C0D"))
        assertFalse(run.monitor.reading("engine.rpm").stale)
    }
}

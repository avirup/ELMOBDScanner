package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.VehicleFileReader
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*

// The whole path, from connecting to values, as the app will use it.
@OptIn(ExperimentalCoroutinesApi::class)
class ScannerRepositoryTest {
    private val rpm = ValueKey("7E8", "engine.rpm")
    private val coolant = ValueKey("7E8", "engine.coolant")
    private val fuel = ValueKey("7E8", "fuel.level")
    private val idle = ValueKey("7E8", "engine.idleTarget")
    private val replies = mapOf("0100" to "7E806410008100001", "0120" to "7E806412000020000", "010C" to "7E804410C1AF8",
        "0105" to "7E803410564", "012F" to "7E803412F80", "2101" to "7E803610154")

    private fun file(protocol: String = "6") = VehicleFileReader().read("""
        {"format": 3, "id": "example.car", "version": 1, "name": "Example", "source": "Test", "licence": "None",
         "protocol": "$protocol", "ecus": [{"address": "7E8", "supports": ["05", "2F"], "reads": [
           {"request": "2101", "bytes": 1, "values": [
             {"id": "engine.idleTarget", "name": "Idle", "width": 8, "factor": 10, "unit": "rpm", "confirmed": false}]}]}]}""")

    private inner class Bench(val test: TestScope) {
        val adapter = SimulatedAdapter(test.backgroundScope).also { car(it, replies) }
        val transports = TransportFactory { adapter.transport() }
        val scanner = ScannerRepository(test.backgroundScope, test.testTimeSource, StandardTestDispatcher(test.testScheduler)) { 5 }

        fun car(adapter: SimulatedAdapter, replies: Map<String, String>) {
            adapter.replies.clear()
            for ((wire, text) in replies) adapter.replies[wire] = SimulatedAdapter.Answer(text)
            adapter.replies["ATDPN"] = SimulatedAdapter.Answer("A6")
        }
        fun pass(time: Duration) { test.advanceTimeBy(time); test.runCurrent() }
        fun want(vararg keys: ValueKey) = scanner.want(keys.associateWith { 1.seconds })
        fun number(key: ValueKey) = ((scanner.readings.value[key]?.sample as? Evidence.Known)?.value as? MeasuredValue.Number)?.value
        fun source(key: ValueKey) = scanner.capabilities.value.find { it.key == key }?.source
        fun support(pid: Int) = scanner.discovered.value.support("7E8", pid)
        fun asked(wire: String) = adapter.received.count { it == wire }
    }
    private fun bench(body: suspend Bench.() -> Unit) = runTest { Bench(this).body() }

    @Test fun connectingGivesValuesAndThenEverythingElse() = bench {
        want(rpm, fuel)
        scanner.connect(transports)
        withTimeout(10.seconds) { scanner.readings.first { it[rpm]?.sample is Evidence.Known } }
        assertEquals(1726.0, number(rpm))
        pass(3.seconds)
        assertEquals(setOf(rpm, coolant, fuel), scanner.capabilities.value.map { it.key }.toSet())
        assertNotNull(number(fuel))
        assertEquals(1, asked("0100"))
        assertEquals(1, asked("0120"))
        assertEquals(Source.Connection, source(fuel))
        assertEquals(emptyList(), scanner.discovered.value.unresolved)
    }

    // A reading waits for the request that is running, never for all of them.
    @Test fun aSlowDiscoveryDoesNotHoldUpReadings() = bench {
        adapter.replies["0120"] = SimulatedAdapter.Answer("7E806412000020001")
        adapter.replies["0140"] = SimulatedAdapter.Answer("7E806414040000000", 5.seconds)
        want(rpm)
        scanner.connect(transports)
        pass(3.seconds)
        assertEquals(1726.0, number(rpm))
        assertIs<Evidence.NotAsked>(support(0x42))
    }

    @Test fun theFileHelpsUntilTheCarAnswers() = bench {
        adapter.replies["0120"] = SimulatedAdapter.Answer("7E806412000000000", 2.seconds)
        want(rpm, fuel, idle)
        scanner.choose(file())
        scanner.connect(transports)
        withTimeout(10.seconds) { scanner.capabilities.first { list -> list.any { it.key == fuel } } }
        assertEquals(Source.VehicleFile, source(fuel))
        pass(6.seconds)
        // The car says that it has no fuel level.
        assertNull(source(fuel))
        assertFalse(fuel in scanner.readings.value)
        assertEquals(840.0, number(idle))
        // Without the file, its readings end at once.
        scanner.choose(null)
        pass(100.milliseconds)
        assertFalse(idle in scanner.readings.value)
        adapter.taken()
        pass(3.seconds)
        assertFalse("2101" in adapter.received)
        assertEquals(1726.0, number(rpm))
    }

    @Test fun aFileForAnotherBusSendsNothing() = bench {
        want(idle)
        scanner.choose(file("8"))
        scanner.connect(transports)
        pass(10.seconds)
        assertFalse("2101" in adapter.received)
        assertNull(source(idle))
    }

    @Test fun aReconnectKeepsDiscoveriesButNotValues() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        val vehicle = scanner.discovered.value.vehicle
        adapter.unplug()
        pass(500.milliseconds)
        assertIs<ScannerState.Reconnecting>(scanner.connection.value)
        assertSame(Evidence.NotAsked, scanner.readings.value.getValue(rpm).sample)
        assertIs<Evidence.Known<Boolean>>(support(0x2F))
        adapter.taken()
        pass(6.seconds)
        assertEquals(1726.0, number(rpm))
        assertSame(vehicle, scanner.discovered.value.vehicle)
        // The first list is read by the search anyway. The other one is still known.
        assertEquals(1, asked("0100"))
        assertEquals(0, asked("0120"))
        assertEquals(Source.Connection, source(rpm))
        assertEquals(Source.LocalCopy, source(fuel))
    }

    @Test fun aMissingEcuCannotTriggerSavedOrFileReads() = bench {
        scanner.choose(file())
        want(rpm, idle)
        scanner.connect(transports)
        pass(5.seconds)
        assertNotNull(number(idle))
        car(adapter, mapOf("0100" to "7E906410000100000"))
        adapter.unplug()
        pass(500.milliseconds)
        adapter.taken()
        pass(6.seconds)
        assertEquals(setOf("7E9"), scanner.discovered.value.ecus)
        assertTrue(scanner.readings.value.isEmpty())
        assertEquals(0, asked("010C"))
        assertEquals(0, asked("2101"))
    }

    private fun Bench.switchBus(first: String) {
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        adapter.replies["010C"] = SimulatedAdapter.Answer("SEARCHING...\r18DAF11004410C1AF8")
        adapter.replies["ATDPN"] = SimulatedAdapter.Answer("A7")
        adapter.replies["0100"] = SimulatedAdapter.Answer(first)
        pass(5.seconds)
    }

    @Test fun aFailedSearchOnANewBusWithdrawsOldReadings() = bench {
        switchBus("NO DATA")
        assertTrue(scanner.capabilities.value.isEmpty())
        assertTrue(scanner.readings.value.isEmpty())
    }

    @Test fun aProtocolChangeWhileAnsweringStartsDiscoveryAgain() = bench {
        switchBus("18DAF11006410000100000")
        assertEquals(setOf("18DAF110"), scanner.discovered.value.ecus)
        assertTrue(scanner.readings.value.isEmpty())
    }

    @Test fun cancellingTheOwnerClearsTheLastSample() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        assertNotNull(number(rpm))
        test.backgroundScope.cancel()
        test.runCurrent()
        assertSame(Evidence.NotAsked, scanner.readings.value.getValue(rpm).sample)
        assertTrue(scanner.capabilities.value.isEmpty())
    }

    @Test fun removingAFileWithdrawsItsQueuedRequest() = bench {
        adapter.replies["0120"] = SimulatedAdapter.Answer("7E806412000020000", 3.seconds)
        scanner.connect(transports)
        withTimeout(5.seconds) { while ("0120" !in adapter.received) delay(1) }
        scanner.choose(file())
        want(idle)
        pass(100.milliseconds)
        assertTrue(idle in scanner.readings.value)
        scanner.choose(null)
        pass(5.seconds)
        assertEquals(0, asked("2101"))
    }

    // The adapter was moved to another car during the pause, or the ECU got new software.
    @Test fun aChangedFirstListWithdrawsTheOldOnes() = bench {
        scanner.connect(transports)
        pass(5.seconds)
        car(adapter, replies + mapOf("0100" to "7E806410008000001", "0120" to "7E806412000000000"))
        adapter.unplug()
        pass(1.seconds)
        adapter.taken()
        pass(6.seconds)
        assertEquals(1, asked("0120"))
        assertNull(source(fuel))
        assertNull(source(rpm))
    }

    @Test fun aChoiceFollowsAutomaticReconnectsOnly() = bench {
        scanner.choose(file())
        want(idle)
        scanner.connect(transports)
        pass(5.seconds)
        assertNotNull(number(idle))
        adapter.unplug()
        pass(6.seconds)
        assertNotNull(number(idle))
        val other = SimulatedAdapter(test.backgroundScope).also { car(it, replies) }
        scanner.connect(TransportFactory { other.transport() })
        pass(6.seconds)
        assertNull(source(idle))
        assertFalse("2101" in other.received)
        scanner.disconnect()
        pass(1.seconds)
        scanner.choose(file())
        scanner.connect(TransportFactory { other.transport() })
        pass(5.seconds)
        assertNotNull(number(idle))
    }

    @Test fun aSilenceProbeCanWithdrawAReading() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        assertNotNull(number(rpm))
        adapter.replies["0100"] = SimulatedAdapter.Answer("7E806410008000000")
        adapter.replies["010C"] = SimulatedAdapter.Answer("NO DATA")
        pass(6.seconds)
        assertNull(source(rpm))
        assertNull(number(rpm))
        assertEquals(2, asked("0100"))
    }

    @Test fun aNewConnectionIsANewCar() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        val vehicle = scanner.discovered.value.vehicle
        val other = SimulatedAdapter(test.backgroundScope).also {
            car(it, mapOf("0100" to "7E806410000100000", "010C" to "7E804410C0FA0"))
        }
        scanner.connect(TransportFactory { other.transport() })
        assertEquals(emptySet(), scanner.discovered.value.ecus)
        assertEquals(emptyMap(), scanner.readings.value)
        pass(6.seconds)
        assertNotSame(vehicle, scanner.discovered.value.vehicle)
        assertNull(source(fuel))
        // The wish stayed.
        assertEquals(1000.0, number(rpm))
        assertEquals(0, adapter.occupied)
    }

    // Whatever is running at that moment, nothing of the first car may reach the second.
    @Test fun carsNeverMixWhenTheConnectionChanges() {
        for (wait in 17L..19L) for (hops in 0..20) bench {
            val seen = mutableListOf<DiscoveryResult>()
            test.backgroundScope.launch(UnconfinedTestDispatcher(test.testScheduler)) { scanner.discovered.collect { seen += it } }
            want(rpm, ValueKey("7E9", "engine.rpm"))
            scanner.connect(transports)
            // Stops between two steps of handling a reply, not only between two replies.
            while ("0120" !in adapter.received) delay(1)
            test.advanceTimeBy(wait)
            delay(1)
            repeat(hops) { yield() }
            val other = SimulatedAdapter(test.backgroundScope).also {
                car(it, mapOf("0100" to "7E906410000100000", "010C" to "7E904410C0FA0"))
            }
            scanner.connect(TransportFactory { other.transport() })
            val second = scanner.discovered.value.vehicle
            pass(6.seconds)
            assertTrue(seen.filter { it.vehicle === second }.all { "7E8" !in it.ecus }, "$wait $hops")
            assertTrue(seen.dropWhile { it.vehicle !== second }.all { it.vehicle === second }, "$wait $hops")
            assertEquals(setOf(ValueKey("7E9", "engine.rpm")), scanner.readings.value.keys, "$wait $hops")
            assertEquals(1000.0, number(ValueKey("7E9", "engine.rpm")), "$wait $hops")
        }
    }

    @Test fun switchingTheIgnitionOnLaterNeedsOneSearch() = bench {
        adapter.replies.clear()
        adapter.car = false
        want(rpm)
        scanner.connect(transports)
        pass(30.seconds)
        assertIs<CarState.Silent>(assertIs<ScannerState.Connected>(scanner.connection.value).car)
        assertEquals(emptyList(), scanner.capabilities.value)
        adapter.car = true
        car(adapter, replies)
        adapter.taken()
        pass(30.seconds)
        assertEquals(emptyList(), adapter.taken())
        scanner.search()
        pass(3.seconds)
        assertEquals(1726.0, number(rpm))
        assertEquals(emptyList(), scanner.discovered.value.unresolved)
    }

    @Test fun aMissingListIsAskedAgainWhenTheCarComesBack() = bench {
        adapter.replies["0120"] = SimulatedAdapter.Answer("NO DATA")
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        assertEquals(listOf(0x20), scanner.discovered.value.unresolved)
        adapter.replies["010C"] = SimulatedAdapter.Answer("NO DATA")
        adapter.replies["0100"] = SimulatedAdapter.Answer("NO DATA")
        pass(10.seconds)
        assertIs<CarState.Quiet>(assertIs<ScannerState.Connected>(scanner.connection.value).car)
        car(adapter, replies)
        pass(15.seconds)
        assertEquals(1726.0, number(rpm))
        assertEquals(emptyList(), scanner.discovered.value.unresolved)
    }

    @Test fun wishesCanChangeAtAnyTime() = bench {
        for (interval in listOf(Duration.ZERO, Duration.INFINITE, (-1).seconds))
            assertFailsWith<IllegalArgumentException> { scanner.want(mapOf(rpm to interval)) }
        scanner.connect(transports)
        pass(5.seconds)
        assertEquals(emptyMap(), scanner.readings.value)
        want(coolant)
        pass(500.milliseconds)
        assertEquals(60.0, number(coolant))
        want(rpm, ValueKey("7E9", "engine.rpm"))
        pass(500.milliseconds)
        assertEquals(setOf(rpm), scanner.readings.value.keys)
    }

    @Test fun disconnectingEndsEverything() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(5.seconds)
        scanner.disconnect()
        pass(1.seconds)
        assertEquals(ScannerState.Disconnected, scanner.connection.value)
        assertSame(Evidence.NotAsked, scanner.readings.value.getValue(rpm).sample)
        assertEquals(0, adapter.occupied)
        adapter.taken()
        scanner.search()
        pass(60.seconds)
        assertEquals(emptyList(), adapter.taken())
    }
}

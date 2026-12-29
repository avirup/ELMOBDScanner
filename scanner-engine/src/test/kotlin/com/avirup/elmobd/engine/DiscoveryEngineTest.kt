package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryEngineTest {
    private val pages = arrayOf("0120" to "7E8064120A0000001", "0140" to "7E8064140C0000000")

    private fun TestScope.session(adapter: SimulatedAdapter) =
        ScannerSession(executor(adapter)).also { backgroundScope.launch { it.run() } }
    private fun TestScope.discovery(adapter: SimulatedAdapter) = DiscoveryEngine(session(adapter)) { 42 }
    private suspend fun DiscoveryEngine.finish() = withTimeout(120.seconds) { run() }
    private fun SimulatedAdapter.asked(page: String) = received.count { it == page }

    @Test fun readsEveryAnnouncedPageOnce() = runTest {
        val adapter = adapter(*pages)
        var clock = 42L
        val discovery = DiscoveryEngine(session(adapter)) { clock }
        discovery.finish()
        val result = discovery.result.value
        assertEquals(emptyList(), result.unresolved)
        assertEquals(listOf("0100", "0120", "0140"), adapter.received.filter { it.startsWith("01") })
        val support = assertIs<Evidence.Known<Boolean>>(result.support("7E8", 0x42))
        assertEquals(42, support.origin.at)
        assertEquals("1.5", support.origin.adapter?.elmVersion)
        // Everything is known, so another run sends nothing.
        adapter.taken()
        clock = 99
        discovery.finish()
        assertEquals(emptyList(), adapter.taken())
        assertEquals(42, discovery.result.value.page("7E8", 0).origin?.at)
    }

    @Test fun readingsCanStartAfterTheFirstPage() = runTest {
        val adapter = adapter(*pages)
        val session = session(adapter)
        val discovery = DiscoveryEngine(session)
        val running = async { discovery.finish() }
        while (discovery.result.value.ecus.isEmpty()) delay(10)
        assertIs<Evidence.Known<Boolean>>(discovery.result.value.support("7E8", 0x0C))
        assertFalse(running.isCompleted)
        session.ask(AdapterCommands.voltage, Lane.Live)
        running.await()
        assertTrue(adapter.received.indexOf("ATRV") < adapter.received.indexOf("0140"))
    }

    @Test fun takesTurnsWithWaitingReadings() = runTest {
        val adapter = adapter(*pages)
        val session = session(adapter)
        session.findCar()
        adapter.taken()
        val waiting = listOf(0x60, 0x80, 0xA0, 0xC0).map { page ->
            launch { session.ask(ObdCommands.supportPage(page), Lane.Live) }
        }
        runCurrent()
        DiscoveryEngine(session).finish()
        waiting.joinAll()
        assertEquals(listOf("0160", "0180", "01A0", "01C0"), adapter.received.filter { it in listOf("0160", "0180", "01A0", "01C0") })
        assertTrue(adapter.received.indexOf("0902") < adapter.received.indexOf("0180"))
    }

    private fun SimulatedAdapter.identity() = received.filter { it.startsWith("09") }

    @Test fun asksWhoTheCarIsBeforeThePages() = runTest {
        val adapter = adapter(*pages, "0902" to vinReply("7E8", CAR_ONE), "0904" to calibrationReply("7E8", "EXAMPLE-001"))
        val discovery = discovery(adapter)
        discovery.finish()
        val expected = listOf("0902", "22F18C", "0904", "22F18C", "0120", "0140")
        assertEquals(expected, adapter.received.filter { it in expected })
        val identity = discovery.result.value.identity
        assertEquals(CAR_ONE, identity.carVin(null))
        assertEquals(mapOf("7E8" to setOf("EXAMPLE-001")), identity.calibrationsByEcu)
        assertTrue(identity.complete)
        discovery.finish()
        assertEquals(2, adapter.identity().size)
    }

    // Many cars have neither. That is no sign that the car went silent.
    @Test fun aCarWithoutAnIdentityIsAskedTwicePerConnection() = runTest {
        val adapter = adapter(*pages)
        val session = session(adapter)
        val discovery = DiscoveryEngine(session)
        repeat(3) { discovery.finish() }
        assertEquals(listOf("0902", "0904", "0904"), adapter.identity())
        assertEquals(1, adapter.asked("0100"))
        assertEquals(1, adapter.asked("22F190"))
        assertEquals(2, adapter.asked("22F18C"))
        assertTrue(discovery.result.value.identity.complete)
        assertIs<CarState.Answering>(session.car.value)
    }

    @Test fun aFileCanRepeatTheStandardVinRead() = runTest {
        val adapter = adapter(*pages)
        val discovery = DiscoveryEngine(session(adapter), retry = { IdentityRequests(vin = "0902") })
        discovery.finish()
        assertEquals(2, adapter.asked("0902"))
        assertEquals(0, adapter.asked("22F190"))
        assertEquals(2, adapter.asked("22F18C"))
    }

    @Test fun addressedVinAndSerialAreIndependent() = runTest {
        val adapter = adapter(*pages,
            "22F190" to frames("7E8", listOf(0x62, 0xF1, 0x90) + CAR_ONE.map { it.code }),
            "22F18C" to frames("7E8", listOf(0x62, 0xF1, 0x8C) + "EXAMPLE-97".map { it.code }))
        val discovery = discovery(adapter)
        discovery.finish()
        assertEquals(CAR_ONE, discovery.result.value.identity.freshVin("7E8"))
        assertEquals("EXAMPLE-97", discovery.result.value.engineSerial("7E8")?.value)
        assertNull(discovery.result.value.engineSerial("7E9"))
    }

    @Test fun onlyWhatIsMissingIsAskedAgain() = runTest {
        val adapter = adapter(*pages, "0902" to "7E8037F0912", "0904" to "7E8037F0921")
        discovery(adapter).finish()
        assertEquals(listOf("0902", "0904", "0904"), adapter.identity())
    }

    @Test fun aLostLinkLeavesTheIdentityOpen() = runTest {
        val adapter = adapter(*pages)
        adapter.replies["0904"] = SimulatedAdapter.Answer("NO DATA", 5.seconds)
        val discovery = discovery(adapter)
        val running = async { discovery.finish() }
        while ("0904" !in adapter.received) delay(1)
        adapter.unplug()
        running.await()
        assertFalse(discovery.result.value.identity.complete)
    }

    @Test fun aRestartDuringTheIdentityIsSurvived() = runTest {
        val adapter = adapter(*pages, "0904" to "ELM327 v1.5", "0902" to vinReply("7E8", CAR_ONE))
        val discovery = discovery(adapter)
        val running = async { discovery.finish() }
        while ("0904" !in adapter.received) delay(1)
        adapter.replies["0904"] = SimulatedAdapter.Answer(calibrationReply("7E8", "EXAMPLE-001"))
        running.await()
        assertEquals(CAR_ONE, discovery.result.value.identity.carVin(null))
        assertEquals(setOf("7E8"), discovery.result.value.identity.calibrationsByEcu.keys)
    }

    @Test fun aMissingPageIsAskedOnceMore() = runTest {
        val adapter = adapter()
        val discovery = discovery(adapter)
        discovery.finish()
        assertEquals(2, adapter.asked("0120"))
        assertEquals(listOf(0x20), discovery.result.value.unresolved)
        assertIs<Evidence.NotAnswered>(discovery.result.value.support("7E8", 0x21))
        // The driver can try again later.
        adapter.replies += pages.associate { (page, text) -> page to SimulatedAdapter.Answer(text) }
        discovery.finish()
        assertEquals(emptyList(), discovery.result.value.unresolved)
        assertEquals(1, adapter.asked("0100"))
    }

    @Test fun aDamagedFirstPageIsAskedAgainWithTheShortLimit() = runTest {
        val adapter = adapter("0100" to "7E8064100BE3EB813\r7E90641", "ATDPN" to "A6", *pages)
        val session = session(adapter)
        session.findCar()
        adapter.replies["0100"] = SimulatedAdapter.Answer("7E8064100BE3EB813\r7E906410000040000")
        val discovery = DiscoveryEngine(session)
        discovery.finish()
        assertEquals(setOf("7E8", "7E9"), discovery.result.value.ecus)
        assertEquals(2, adapter.asked("0100"))
    }

    @Test fun endsInTimeAndKeepsWhatItHas() = runTest {
        val adapter = adapter("0120" to "7E8064120A0000001")
        adapter.replies["0140"] = SimulatedAdapter.Answer("NO DATA", 7.seconds)
        val session = session(adapter)
        session.findCar()
        val start = currentTime
        val discovery = DiscoveryEngine(session)
        discovery.finish()
        assertEquals(10_000, currentTime - start)
        assertIs<Evidence.Known<Boolean>>(discovery.result.value.support("7E8", 0x21))
        assertEquals(listOf(0x40), discovery.result.value.unresolved)
        // The request that was still running does not harm the next one.
        assertIs<ExchangeResult.Replied<*>>(session.ask(AdapterCommands.voltage, Lane.Live))
    }

    @Test fun findingTheCarDoesNotUseUpTheTime() = runTest {
        val adapter = adapter(*pages)
        adapter.replies["0100"] = SimulatedAdapter.Answer("SEARCHING...\r7E8064100BE3EB813", 20.seconds)
        adapter.replies["ATDPN"] = SimulatedAdapter.Answer("A6")
        val discovery = discovery(adapter)
        discovery.finish()
        assertEquals(emptyList(), discovery.result.value.unresolved)
    }

    @Test fun aRestartIsSurvived() = runTest {
        val adapter = adapter(*pages, "0120" to "ELM327 v1.5")
        val discovery = discovery(adapter)
        val running = async { discovery.finish() }
        while ("0120" !in adapter.received) delay(1)
        adapter.replies["0120"] = SimulatedAdapter.Answer(pages[0].second)
        running.await()
        assertEquals(2, adapter.asked("0120"))
        assertEquals(emptyList(), discovery.result.value.unresolved)
    }

    @Test fun aLostLinkOrASilentCarEndsIt() = runTest {
        val silent = discovery(adapter().apply { car = false })
        silent.finish()
        assertEquals(emptySet(), silent.result.value.ecus)
        val adapter = adapter(*pages)
        adapter.replies["0120"] = SimulatedAdapter.Answer("NO DATA", 5.seconds)
        val session = session(adapter)
        session.findCar()
        val discovery = DiscoveryEngine(session)
        val running = async { discovery.finish() }
        advanceTimeBy(1.seconds)
        adapter.unplug()
        runCurrent()
        assertTrue(running.isCompleted)
        assertEquals(setOf("7E8"), discovery.result.value.ecus)
    }

    @Test fun aDiscoveryCannotUseAnotherCarsHistory() = runTest {
        assertFailsWith<IllegalArgumentException> {
            DiscoveryEngine(session(adapter()), DiscoveryResult(VehicleScope()))
        }
    }

    @Test fun aRestartRechecksTheResponders() = runTest {
        val adapter = adapter("0100" to "7E806410000100001\r7E906410000100000",
            "0120" to "ELM327 v1.5", "ATDPN" to "A6")
        val discovery = discovery(adapter)
        val running = async { discovery.finish() }
        while ("0120" !in adapter.received) delay(1)
        adapter.replies["0100"] = SimulatedAdapter.Answer("7E806410000100000")
        running.await()
        assertEquals(setOf("7E8"), discovery.result.value.ecus)
        assertEquals(Source.LocalCopy, discovery.result.value.support("7E9", 12).origin?.source)
    }

    @Test fun aKnownBusIncludesQueueTimeInTheDeadline() = runTest {
        val adapter = adapter()
        val session = session(adapter)
        session.findCar()
        adapter.replies["010C"] = SimulatedAdapter.Answer("7E804410C1AF8", 6.seconds)
        adapter.replies["0120"] = SimulatedAdapter.Answer("7E806412000000000", 6.seconds)
        val live = launch { session.ask(ObdCommands.readings(listOf(12)), Lane.Live) }
        runCurrent()
        val start = currentTime
        DiscoveryEngine(session).finish()
        assertEquals(10_000, currentTime - start)
        live.join()
    }

    @Test fun aRestartCanWithdrawThePageBeingRetried() = runTest {
        val adapter = adapter("0120" to "ELM327 v1.5", "ATDPN" to "A6")
        val discovery = discovery(adapter)
        val running = async { discovery.finish() }
        while ("0120" !in adapter.received) delay(1)
        adapter.replies["0100"] = SimulatedAdapter.Answer("7E806410000100000")
        running.await()
        assertEquals(2, adapter.asked("0100"))
        assertEquals(1, adapter.asked("0120"))
        assertIs<Evidence.Unsupported>(discovery.result.value.support("7E8", 0x21))
    }

    @Test fun concurrentCallersShareOneRetryBudget() = runTest {
        val adapter = adapter()
        val discovery = discovery(adapter)
        List(3) { async { discovery.finish() } }.awaitAll()
        assertEquals(2, adapter.asked("0120"))
    }

    @Test fun cachedSearchDoesNotSpendANewPageZeroAttempt() = runTest {
        val adapter = adapter("0100" to "7E806410000000000\r7E90641", "ATDPN" to "A6")
        val discovery = discovery(adapter)
        discovery.finish()
        assertEquals(2, adapter.asked("0100"))
        discovery.finish()
        assertEquals(4, adapter.asked("0100"))
    }

    @Test fun aFreshSearchAfterSilenceReplacesTheCachedPage() = runTest {
        val adapter = adapter(*pages)
        val session = session(adapter)
        val discovery = DiscoveryEngine(session)
        discovery.finish()
        adapter.replies["0100"] = SimulatedAdapter.Answer("NO DATA")
        repeat(3) { session.ask(ObdCommands.supportPage(0x60), Lane.Live) }
        assertIs<CarState.Quiet>(session.car.value)
        adapter.replies["0100"] = SimulatedAdapter.Answer("7E806410000100000")
        discovery.finish()
        val current = discovery.result.value
        assertIs<Evidence.Unsupported>(current.support("7E8", 0x42))
        adapter.taken()
        discovery.finish()
        assertSame(current, discovery.result.value)
        assertTrue(adapter.received.isEmpty())
    }
}

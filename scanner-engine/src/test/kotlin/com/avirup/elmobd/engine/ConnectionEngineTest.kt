package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionEngineTest {
    private val answering = CarState.Answering(Protocol.Can11Fast)

    private inner class Bench(val test: TestScope) {
        val adapter = SimulatedAdapter(test.backgroundScope)
        // When each transport was created.
        val tries = mutableListOf<Long>()
        val transports = TransportFactory { tries += test.testScheduler.currentTime; adapter.transport() }
        val events = mutableListOf<WireEvent>()
        val job = Job(test.backgroundScope.coroutineContext[Job])
        val engine = ConnectionEngine(CoroutineScope(test.backgroundScope.coroutineContext + job), test.testTimeSource,
            StandardTestDispatcher(test.testScheduler)) { events += it }
        val seen = mutableListOf<ScannerState>()
        fun session() = (engine.state.value as? ScannerState.Connected)?.session
        init {
            test.backgroundScope.launch { engine.state.collect { seen += it } }
            test.runCurrent()
        }

        // Limited, so a missing state fails at once instead of hanging.
        suspend fun reaches(what: (ScannerState) -> Boolean) = withTimeout(300.seconds) { engine.state.first(what) }
        suspend fun connected() = reaches { it is ScannerState.Connected && it.car == answering }
        suspend fun failed() = assertIs<ScannerState.Failed>(reaches { it is ScannerState.Failed }).reason
        // Loses the link and waits until it is back or given up.
        suspend fun lose() {
            adapter.unplug()
            reaches { it is ScannerState.Reconnecting || it is ScannerState.Failed }
        }
        suspend fun until(done: () -> Boolean) = withTimeout(60.seconds) { while (!done()) delay(10) }
        fun count(command: String) = adapter.received.count { it == command }
    }
    private fun bench(body: suspend Bench.() -> Unit) = runTest { Bench(this).body() }

    @Test fun aBrokenLoggerCannotEndAConnection() = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        var calls = 0
        val engine = ConnectionEngine(backgroundScope, testTimeSource, StandardTestDispatcher(testScheduler)) {
            calls++
            error("Log unavailable")
        }
        engine.connect(TransportFactory { adapter.transport() })
        withTimeout(5.seconds) { engine.state.first { it is ScannerState.Connected && it.car == answering } }
        assertTrue(calls > 1)
        engine.disconnect()
        withTimeout(5.seconds) { engine.state.first { it == ScannerState.Disconnected } }
    }

    @Test fun aFullLogSaysHowMuchIsMissing() = runTest {
        val seen = mutableListOf<String>()
        val log = EventLog(backgroundScope, StandardTestDispatcher(testScheduler)) { seen += it.text }
        repeat(EventLog.LIMIT + 5) { log.add(WireEvent(1.seconds, WireEvent.Kind.Note, "$it")) }
        runCurrent()
        assertEquals(EventLog.LIMIT, seen.size)
        log.add(WireEvent(2.seconds, WireEvent.Kind.Note, "next"))
        runCurrent()
        assertEquals(listOf("5 events lost", "next"), seen.takeLast(2))
    }

    @Test fun connectsAndDisconnects() = bench {
        engine.connect(transports)
        connected()
        val session = assertNotNull(session())
        val firmware = Firmware("ELM327 v1.5", "1.5")
        assertEquals(listOf(ScannerState.Disconnected, ScannerState.Connecting,
            ScannerState.Connected(firmware, CarState.Searching, session),
            ScannerState.Connected(firmware, answering, session)), seen)
        engine.disconnect()
        reaches { it == ScannerState.Disconnected }
        assertNull(session())
        assertEquals(0, adapter.occupied)
        assertEquals(LinkLoss.ClosedByApp, assertIs<ExchangeResult.LinkLost>(session.findCar()).reason)
        test.advanceTimeBy(300.seconds)
        assertEquals(1, tries.size)
    }

    @Test fun theSessionIsHiddenUntilTheAdapterIsReady() = bench {
        engine.connect(transports)
        test.advanceTimeBy(350)
        assertTrue(adapter.received.isNotEmpty())
        assertNull(session())
        assertEquals(ScannerState.Connecting, engine.state.value)
        withTimeout(1.seconds) { engine.state.first { it is ScannerState.Connected } }
        assertTrue("ATSP0" in adapter.received)
    }

    @Test fun aRefusedConnectionIsTriedTwice() = bench {
        adapter.refusesConnections = 5
        engine.connect(transports)
        assertEquals(LinkLoss.Unreachable, failed())
        assertEquals(listOf(0L, 1_300), tries)
        // Connecting again is the retry, also for the same adapter.
        adapter.refusesConnections = 1
        engine.connect(transports)
        connected()
        assertEquals(4, tries.size)
        assertEquals(1, adapter.occupied)
    }

    @Test fun connectingHasATimeLimit() = bench {
        adapter.unreachable = true
        engine.connect(transports)
        assertEquals(LinkLoss.Unreachable, failed())
        assertEquals(31_000, test.currentTime)
        assertEquals(0, adapter.occupied)
    }

    @Test fun aFirstConnectionEndsWithOneReset() = bench {
        adapter.silent += "ATI"
        engine.connect(transports)
        assertEquals(LinkLoss.NoPrompt, failed())
        assertEquals(listOf("ATE0", "ATI", "ATE0", "ATI", "ATZ", "ATE0", "ATI"), adapter.received)
        assertEquals(0, adapter.occupied)
        assertFalse(seen.any { it is ScannerState.Reconnecting })
    }

    @Test fun aResetCanRescueAnAdapterThatRefusesHeaders() = bench {
        adapter.replies["ATH1"] = SimulatedAdapter.Answer("?")
        engine.connect(transports)
        until { "ATZ" in adapter.received }
        adapter.replies.clear()
        connected()
        assertEquals(3, tries.size)
    }

    @Test fun aBusyAdapterIsStillReset() = bench {
        adapter.silent += "ATI"
        // The last connection left the adapter working, so the first reset only stops that.
        engine.connect(transports)
        until { tries.size == 3 }
        adapter.silent.clear()
        adapter.replies["ATZ"] = SimulatedAdapter.Answer("STOPPED")
        until { count("ATZ") == 1 }
        delay(100)
        // The second prompt of the interrupted command.
        adapter.says("?\r\r>")
        adapter.replies.clear()
        connected()
        // Nothing was cut off or repeated, so every reply was paired with its own command.
        assertEquals(listOf("ATZ", "ATZ", "ATE0", "ATI", "ATL0", "ATS0", "ATH1", "ATM0", "ATSP0", "0100", "ATDPN"),
            adapter.received.drop(4))
    }

    @Test fun aLostLinkIsReplacedAtMostThreeTimes() = bench {
        engine.connect(transports)
        connected()
        repeat(3) { lose(); connected() }
        assertTrue(test.currentTime < 60_000)
        lose()
        assertEquals(ScannerState.Failed(LinkLoss.Disconnected, worked = true), engine.state.value)
        assertEquals(4, tries.size)
        assertEquals(0, adapter.occupied)
        assertNull(session())
        assertEquals(0, count("ATZ"))
    }

    @Test fun anAdapterThatIsGoneIsGivenUp() = bench {
        engine.connect(transports)
        connected()
        // Each try takes so long that no more than three would ever fit into one minute.
        adapter.unreachable = true
        lose()
        assertEquals(LinkLoss.Unreachable, failed())
        assertEquals(4, tries.size)
    }

    @Test fun aConnectionThatHeldStartsWithACleanSlate() = bench {
        engine.connect(transports)
        connected()
        repeat(5) {
            delay(61_000)
            lose()
            assertEquals(ScannerState.Reconnecting(LinkLoss.Disconnected), engine.state.value)
            connected()
        }
        assertEquals(6, tries.size)
    }

    @Test fun troubleWithTheFirstConnectionDoesNotCountLater() = bench {
        adapter.refusesConnections = 1
        engine.connect(transports)
        connected()
        repeat(3) { lose(); connected() }
        assertEquals(5, tries.size)
    }

    @Test fun aSleepingAdapterIsGivenTimeToFallAsleep() = bench {
        engine.connect(transports)
        connected()
        val asleep = test.currentTime
        adapter.says("LP ALERT\r")
        reaches { it == ScannerState.Reconnecting(LinkLoss.Asleep) }
        connected()
        assertEquals(asleep + 3_000, tries.last())
    }

    @Test fun aFaultIsRememberedForTheNextConnection() = bench {
        engine.connect(transports)
        connected()
        adapter.received.clear()
        adapter.says("ERR94\r\r>")
        lose()
        connected()
        assertTrue(adapter.received.indexOf("ATFE") in 0 until adapter.received.indexOf("0100"))
    }

    @Test fun theFailedRequestIsNotRepeated() = bench {
        engine.connect(transports)
        connected()
        adapter.silent += "0120"
        val result = assertNotNull(session()).ask(ObdCommands.supportPage(0x20), Lane.Live)
        assertIs<ExchangeResult.TimedOut>(result)
        connected()
        assertEquals(1, count("0120"))
    }

    @Test fun anotherAdapterReplacesTheFirst() = bench {
        engine.connect(transports)
        connected()
        val other = SimulatedAdapter(test.backgroundScope).apply { banner = "ELM327 v2.1" }
        var occupiedThen = -1
        engine.connect({ occupiedThen = adapter.occupied; other.transport() }, Protocol.Can11Fast)
        reaches { it is ScannerState.Connected && it.firmware?.elmVersion == "2.1" && it.car is CarState.Answering }
        assertEquals(0, occupiedThen)
        assertTrue("ATTPA6" in other.received)
        assertEquals(1, tries.size)
    }

    @Test fun disconnectingWorksAtAnyMoment() = runTest {
        // While opening, during setup, during the search, while connected, and between two tries.
        for (moment in listOf(100, 400, 1_000, 5_000, null)) {
            val bench = Bench(this)
            bench.engine.connect(bench.transports)
            advanceTimeBy((moment ?: 5_000).milliseconds)
            if (moment == null) { bench.adapter.unplug(); advanceTimeBy(500) }
            bench.engine.disconnect()
            runCurrent()
            assertEquals(ScannerState.Disconnected, bench.engine.state.value, "$moment")
            assertEquals(0, bench.adapter.occupied, "$moment")
            val sent = bench.adapter.received.size
            advanceTimeBy(100.seconds)
            assertEquals(1, bench.tries.size, "$moment")
            assertEquals(sent, bench.adapter.received.size, "$moment")
        }
    }

    @Test fun aFactoryFailureDoesNotStopFutureConnections() = bench {
        var attempts = 0
        engine.connect(TransportFactory {
            attempts++
            throw IOException("Adapter unavailable")
        })
        assertEquals(LinkLoss.Unreachable, failed())
        assertEquals(2, attempts)
        engine.connect(transports)
        connected()
    }

    @Test fun reachingTheAdapterOnTheFirstTryStillAllowsAReset() = bench {
        adapter.silent += "ATI"
        engine.connect(transports)
        until { count("ATI") == 1 }
        adapter.silent.clear()
        adapter.refusesConnections = 1
        connected()
        assertEquals(3, tries.size)
        assertEquals(1, count("ATZ"))
    }

    @Test fun setupTimeDoesNotRestoreTheRecoveryBudget() = bench {
        engine.connect(transports)
        connected()
        repeat(2) { lose(); connected() }
        adapter.replies["ATI"] = SimulatedAdapter.Answer("ELM327 v1.5", 4.seconds)
        lose()
        connected()
        // More than a minute since open, less than a minute since setup finished.
        delay(56_500.milliseconds)
        lose()
        assertEquals(LinkLoss.Disconnected, failed())
        assertEquals(4, tries.size)
    }

    private suspend fun Bench.connectWithDelayedClose(): CompletableDeferred<Unit> {
        val released = CompletableDeferred<Unit>()
        engine.connect(TransportFactory {
            object : Transport by adapter.transport() {
                override suspend fun awaitClosed() { released.await() }
            }
        })
        connected()
        return released
    }

    @Test fun disconnectWaitsForAsynchronousRelease() = bench {
        val released = connectWithDelayedClose()
        engine.disconnect()
        test.runCurrent()
        val closing = engine.state.value
        val old = session()
        released.complete(Unit)
        reaches { it == ScannerState.Disconnected }
        assertNull(old)
        assertEquals(ScannerState.Closing, closing)
    }

    @Test fun replacementWaitsForAsynchronousRelease() = bench {
        val released = connectWithDelayedClose()
        engine.connect(transports)
        test.runCurrent()
        val openedEarly = tries.isNotEmpty()
        released.complete(Unit)
        connected()
        assertFalse(openedEarly)
        assertEquals(1, tries.size)
    }

    @Test fun aStuckReleaseFailsAndRetryStillRespectsOwnership() = bench {
        val released = connectWithDelayedClose()
        engine.disconnect()
        assertEquals(LinkLoss.ReleaseTimeout, failed())
        engine.connect(transports)
        test.runCurrent()
        assertEquals(ScannerState.Connecting, engine.state.value)
        test.advanceTimeBy(1.seconds)
        assertTrue(tries.isEmpty())
        released.complete(Unit)
        connected()
        assertEquals(1, tries.size)
    }

    @Test fun aStuckReleaseStillEndsInDisconnected() = bench {
        val released = connectWithDelayedClose()
        engine.disconnect()
        assertEquals(LinkLoss.ReleaseTimeout, failed())
        test.advanceTimeBy(60.seconds)
        assertIs<ScannerState.Failed>(engine.state.value)
        released.complete(Unit)
        reaches { it == ScannerState.Disconnected }
        engine.connect(transports)
        connected()
    }

    @Test fun aRetryDuringAStuckReleaseCanBeCancelled() = bench {
        val released = connectWithDelayedClose()
        engine.disconnect()
        failed()
        engine.connect(transports)
        test.advanceTimeBy(1.seconds)
        engine.disconnect()
        test.runCurrent()
        assertEquals(ScannerState.Closing, engine.state.value)
        // Closing never lasts longer than the limit.
        test.advanceTimeBy(5_001.milliseconds)
        assertEquals(ScannerState.Failed(LinkLoss.ReleaseTimeout), engine.state.value)
        released.complete(Unit)
        reaches { it == ScannerState.Disconnected }
        assertTrue(tries.isEmpty())
    }

    @Test fun aStuckReleaseKeepsTheFirstReasonInTheLog() = bench {
        val released = connectWithDelayedClose()
        adapter.unplug()
        assertEquals(LinkLoss.ReleaseTimeout, failed())
        test.runCurrent() // Drain the asynchronous log.
        val notes = events.filter { it.kind == WireEvent.Kind.Note }.map { it.text }
        assertEquals(listOf("Connection ended: Disconnected", "Transport release timed out"), notes.takeLast(2))
        // Disconnecting after a failure also ends once the link is free.
        engine.disconnect()
        released.complete(Unit)
        reaches { it == ScannerState.Disconnected }
    }

    @Test fun closingIsVisibleDuringACancelledOpen() = bench {
        val released = CompletableDeferred<Unit>()
        engine.connect(TransportFactory {
            object : Transport by adapter.transport() {
                override suspend fun awaitClosed() { released.await() }
            }
        })
        test.advanceTimeBy(100)
        engine.disconnect()
        test.runCurrent()
        assertEquals(ScannerState.Closing, engine.state.value)
        released.complete(Unit)
        reaches { it == ScannerState.Disconnected }
    }

    @Test fun recoveryUsesTheObservedProtocolAndKeepsOneLogClock() = bench {
        engine.connect(transports, Protocol.KwpFastStart)
        connected()
        lose()
        connected()
        assertEquals(1, count("ATTPA5"))
        assertEquals(1, count("ATTPA6"))
        assertFalse(ScannerState.Closing in seen)
        test.runCurrent()
        assertEquals(adapter.received, events.filter { it.kind == WireEvent.Kind.Sent }.map { it.text })
        assertTrue(events.any { it.kind == WireEvent.Kind.Received })
        assertTrue(events.any { it.kind == WireEvent.Kind.Note && "Disconnected" in it.text })
        assertTrue(events.zipWithNext().all { (a, b) -> a.at <= b.at })
    }

    @Test fun endingTheAppFreesTheAdapter() = bench {
        engine.connect(transports)
        connected()
        job.cancel()
        test.runCurrent()
        assertEquals(0, adapter.occupied)
        assertNull(session())
        assertEquals(ScannerState.Disconnected, engine.state.value)
    }
}

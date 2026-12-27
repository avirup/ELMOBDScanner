package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ScannerSessionTest {
    private val setup = listOf("ATE0", "ATI", "ATL0", "ATS0", "ATH1", "ATM0")
    private val page0 = mapOf(0 to listOf(0xBE, 0x3E, 0xB8, 0x13))

    private class Running(val session: ScannerSession, val ended: Deferred<LinkLoss>, val job: Job)

    private fun TestScope.run(adapter: SimulatedAdapter, hint: Protocol? = null, canBlocked: Boolean = false): Running {
        val link = CommandExecutor(adapter.transport(), backgroundScope, testTimeSource).also { it.start() }
        val session = ScannerSession(link, hint, canBlocked)
        val ended = CompletableDeferred<LinkLoss>()
        return Running(session, ended, backgroundScope.launch { ended.complete(session.run()) })
    }
    private fun TestScope.adapter(vararg replies: Pair<String, String>) = SimulatedAdapter(backgroundScope).apply {
        replies.forEach { (command, text) -> this.replies[command] = SimulatedAdapter.Answer(text) }
    }
    private fun SimulatedAdapter.taken() = received.toList().also { received.clear() }
    // Limited, so a missing answer fails at once instead of hanging.
    private suspend fun ScannerSession.get(page: Int) =
        withTimeout(200.seconds) { ask(ObdCommands.supportPage(page), Lane.Live) }
    private suspend fun ScannerSession.search() = withTimeout(200.seconds) { findCar() }
    private suspend fun Running.end() = withTimeout(1.seconds) { ended.await() }
    private fun ExchangeResult<*>.car() = assertNotNull(assertIs<ExchangeResult.Replied<*>>(this).exchange.car)
    private fun ExchangeResult<*>.data() = car().answers.associate { it.ecu to assertIs<EcuAnswer.Data<*>>(it).value }
    private fun reason(result: ExchangeResult<*>) = assertIs<ExchangeResult.LinkLost>(result).reason

    @Test fun findsTheCarAndDecodesItsFirstReply() = runTest {
        val adapter = adapter()
        val session = run(adapter).session
        assertEquals(CarState.Searching, session.car.value)
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
        assertEquals("1.5", session.firmware?.elmVersion)
        assertEquals(setup + "ATSP0" + "0100" + "ATDPN", adapter.taken())
        // The first reply is kept, so asking for a known car sends nothing.
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertEquals(emptyList(), adapter.taken())
    }

    @Test fun looksForTheCarWithoutBeingAsked() = runTest {
        val session = run(adapter()).session
        advanceTimeBy(10_000)
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
    }

    @Test fun theAdapterMayFindAnotherProtocolThanTheHint() = runTest {
        val adapter = adapter("0100" to "SEARCHING...\r18DAF110064100BE3EB813", "ATDPN" to "A7")
        val session = run(adapter, Protocol.Can11Fast).session
        val reply = session.search()
        assertEquals(Protocol.Can29Fast, reply.car().protocol)
        assertEquals(listOf(page0), reply.data().values.toList())
        assertEquals("ATTPA6", adapter.received[setup.size])
    }

    @Test fun aSilentCarIsSearchedTwiceAndCanBeAskedAgain() = runTest {
        val adapter = adapter().apply { car = false }
        val session = run(adapter).session
        session.search()
        assertEquals(CarState.Silent(AdapterError.UnableToConnect), session.car.value)
        assertEquals(setup + "ATSP0" + "0100" + "ATFE" + "0100", adapter.taken())
        // Readings do not start a long search, but the adapter still answers.
        assertSame(ExchangeResult.NoCar, session.get(0x20))
        assertIs<ExchangeResult.Replied<Double?>>(session.ask(AdapterCommands.voltage, Lane.Live))
        assertEquals(listOf("ATRV"), adapter.taken())
        session.search()
        assertEquals(listOf("0100"), adapter.taken())
        adapter.car = true
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
    }

    @Test fun anOldFaultNoLongerHidesTheCar() = runTest {
        val adapter = adapter().apply { canBlocked = true }
        val session = run(adapter).session
        val seen = mutableListOf<CarState>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { session.car.collect { seen += it } }
        assertEquals(mapOf("7E8" to page0), session.search().data())
        runCurrent()
        assertEquals(listOf(CarState.Searching, CarState.Answering(Protocol.Can11Fast)), seen)
    }

    @Test fun theSecondSearchIsSkippedWhenItCannotHelp() = runTest {
        // The adapter does not know ATFE, or it was already sent for a known fault.
        for (known in listOf(false, true)) {
            val adapter = adapter().apply { car = false }
            if (!known) adapter.replies["ATFE"] = SimulatedAdapter.Answer("?")
            run(adapter, canBlocked = known).session.search()
            assertEquals(1, adapter.received.count { it == "0100" })
            assertEquals(1, adapter.received.count { it == "ATFE" })
        }
    }

    @Test fun aMismatchClosesTheLinkBeforeAnythingElseIsSent() = runTest {
        val adapter = adapter("0120" to "7E806414080000001")
        val running = run(adapter)
        running.session.search()
        val wrong = async { running.session.get(0x20) }
        runCurrent()
        val next = async { running.session.get(0x40) }
        assertEquals(LinkLoss.Mismatch, reason(wrong.await()))
        assertEquals(LinkLoss.Mismatch, reason(next.await()))
        assertEquals(LinkLoss.Mismatch, running.end())
        assertEquals("0120", adapter.received.last())
    }

    @Test fun nothingIsAskedWhileTheCarNeedsMoreTime() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val running = run(adapter)
        running.session.search()
        assertIs<EcuAnswer.Waiting>(running.session.get(0x20).car().answers.single())
        val asked = currentTime
        val next = async { running.session.get(0x40) }
        advanceTimeBy(4_900)
        assertEquals("0120", adapter.received.last())
        next.await()
        assertEquals(5_020, currentTime - asked)
        // A lost link does not wait for it.
        running.session.get(0x20)
        val last = async { running.session.get(0x40) }
        runCurrent()
        adapter.unplug()
        assertEquals(LinkLoss.Disconnected, running.end())
        assertEquals(LinkLoss.Disconnected, reason(last.await()))
    }

    @Test fun aRestartFindsTheCarAgainBeforeTheNextRequest() = runTest {
        val adapter = adapter("0120" to "7E806412080000001")
        val session = run(adapter).session
        session.search()
        adapter.taken()
        adapter.says("LV RESET\r\r>")
        runCurrent()
        // Reading the voltage first must not hide that the car has to be found again.
        session.ask(AdapterCommands.voltage, Lane.Live)
        assertEquals(CarState.Searching, session.car.value)
        assertEquals(mapOf("7E8" to mapOf(0x20 to listOf(0x80, 0, 0, 1))), session.get(0x20).data())
        assertEquals(setup + "ATFE" + "ATSP0" + "ATRV" + "0100" + "ATDPN" + "0120", adapter.taken())
    }

    @Test fun aRestartDuringTheSearchSearchesOnceMore() = runTest {
        for (known in listOf(false, true)) {
            val adapter = adapter("0100" to "SEARCHING...ERR94")
            val session = run(adapter, canBlocked = known).session
            session.search()
            // It restarts every time, so readings must not search again and again.
            assertEquals(CarState.Silent(AdapterError.Other), session.car.value)
            assertEquals(2, adapter.received.count { it == "0100" })
            assertEquals(if (known) 2 else 1, adapter.received.count { it == "ATFE" })
            assertTrue(session.canBlocked)
        }
    }

    @Test fun anUnknownProtocolIsNeverGuessed() = runTest {
        for ((text, code) in listOf("AA" to 'A', "?" to null)) {
            val session = run(adapter("ATDPN" to text)).session
            assertNull(assertIs<ExchangeResult.Replied<*>>(session.search()).exchange.car)
            assertEquals(CarState.Unreadable(code), session.car.value)
            assertSame(ExchangeResult.NoCar, session.get(0x20))
        }
    }

    @Test fun anUnusableAdapterEndsTheConnection() = runTest {
        for ((text, loss) in listOf("?" to LinkLoss.NoHeaders, "LV RESET" to LinkLoss.Unstable)) {
            val adapter = adapter("ATH1" to text)
            val running = run(adapter)
            assertEquals(loss, reason(running.session.search()))
            assertEquals(loss, running.end())
            assertFalse("0100" in adapter.received)
        }
    }

    @Test fun noAnswerIsNotTheSameAsNoCar() = runTest {
        val adapter = adapter("0140" to "UNABLE TO CONNECT")
        val session = run(adapter).session
        session.search()
        assertEquals(emptyList(), session.get(0x20).car().answers)
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
        // Now the adapter itself has given the car up.
        session.get(0x40)
        assertEquals(CarState.Silent(AdapterError.UnableToConnect), session.car.value)
        assertSame(ExchangeResult.NoCar, session.get(0x20))
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
    }

    @Test fun aProtocolFoundOnTheWayIsUsedForThatReply() = runTest {
        val adapter = adapter("0120" to "SEARCHING...\r18DAF11006412080000001")
        val session = run(adapter).session
        session.search()
        adapter.replies["ATDPN"] = SimulatedAdapter.Answer("A7")
        assertEquals(Protocol.Can29Fast, session.get(0x20).car().protocol)
        assertEquals(CarState.Answering(Protocol.Can29Fast), session.car.value)
        // The kept first reply belonged to the other protocol.
        adapter.replies["0100"] = SimulatedAdapter.Answer("18DAF110064100BE3EB813")
        assertEquals(Protocol.Can29Fast, session.search().car().protocol)
        assertEquals(CarState.Answering(Protocol.Can29Fast), session.car.value)
    }

    @Test fun equalRequestsShareOneDecodedReply() = runTest {
        val adapter = adapter("0120" to "7E806412080000001")
        val session = run(adapter).session
        val both = (1..2).map { async { session.get(0x20) } }.awaitAll()
        assertSame(both[0], both[1])
        assertEquals(1, adapter.received.count { it == "0120" })
    }

    @Test fun anInvalidSettingCannotStopTheWorker() = runTest {
        val adapter = adapter()
        val session = run(adapter).session
        assertFailsWith<IllegalArgumentException> { session.ask(AdapterCommands.protocolHint('6'), Lane.Live) }
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertFalse("ATTPA6" in adapter.received)
    }

    @Test fun startupAndALiveReadShareTheSilentSearch() = runTest {
        val adapter = adapter().apply { car = false }
        val session = run(adapter).session
        val live = async(start = CoroutineStart.UNDISPATCHED) { session.get(0x20) }
        assertSame(ExchangeResult.NoCar, live.await())
        advanceTimeBy(40_000)
        assertEquals(2, adapter.received.count { it == "0100" })
    }

    @Test fun aTimeoutClearingFaultsIsReturnedToTheSearchCaller() = runTest {
        val adapter = adapter().apply { car = false; silent += "ATFE" }
        val running = run(adapter)
        assertEquals("ATFE", assertIs<ExchangeResult.TimedOut>(running.session.search()).command)
        assertEquals(LinkLoss.NoPrompt, running.end())
    }

    @Test fun noSpeculativeClearAfterTheFinalSearch() = runTest {
        val adapter = adapter("0100" to "ELM327 v1.5")
        val session = run(adapter).session
        val search = async(start = CoroutineStart.UNDISPATCHED) { session.search() }
        advanceTimeBy(200)
        adapter.replies["0100"] = SimulatedAdapter.Answer("UNABLE TO CONNECT")
        search.await()
        assertEquals(2, adapter.received.count { it == "0100" })
        assertFalse("ATFE" in adapter.received)
    }

    @Test fun twoRestartsDoNotLetReadingsLoopThroughSetup() = runTest {
        val adapter = adapter("0100" to "ERR94")
        val session = run(adapter).session
        session.search()
        repeat(2) { assertSame(ExchangeResult.NoCar, session.get(0x20)) }
        assertEquals(2, adapter.received.count { it == "0100" })
        adapter.replies.clear()
        assertEquals(mapOf("7E8" to page0), session.search().data())
    }

    @Test fun aResetInvalidatesTheFirstReplyImmediately() = runTest {
        val session = run(adapter()).session
        session.search()
        session.ask(AdapterCommands.reset, Lane.Live)
        assertEquals(CarState.Searching, session.car.value)
        assertNull(session.firmware)
    }

    @Test fun anotherPendingReplyExtendsTheWaitEvenForAdapterReads() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val session = run(adapter).session
        session.search()
        session.get(0x20)
        val start = currentTime
        val next = async { session.ask(AdapterCommands.voltage, Lane.Live) }
        advanceTimeBy(4_000)
        adapter.says("7E8037F0178\r>")
        advanceTimeBy(4_900)
        assertEquals("0120", adapter.received.last())
        assertIs<ExchangeResult.Replied<*>>(next.await())
        assertEquals(9_020, currentTime - start)
    }

    @Test fun aLateMismatchStopsTheNextRequest() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val running = run(adapter)
        running.session.search()
        running.session.get(0x20)
        adapter.says("7E806414080000001\r>")
        assertEquals(LinkLoss.Mismatch, reason(running.session.get(0x40)))
        assertEquals(LinkLoss.Mismatch, running.end())
        assertEquals("0120", adapter.received.last())
    }

    @Test fun stoppingTheSessionAnswersEveryone() = runTest {
        val running = run(adapter())
        val asked = listOf(async { running.session.get(0x20) }, async { running.session.search() })
        advanceTimeBy(1_000)
        running.job.cancelAndJoin()
        withTimeout(1.seconds) { asked.awaitAll() }.forEach { assertEquals(LinkLoss.ClosedByApp, reason(it)) }
        assertEquals(LinkLoss.ClosedByApp, reason(running.session.get(0x20)))
    }
}

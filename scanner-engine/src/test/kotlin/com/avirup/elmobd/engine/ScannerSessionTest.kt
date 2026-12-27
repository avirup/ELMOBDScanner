package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ScannerSessionTest {
    private val page0 = mapOf(0 to listOf(0xBE, 0x3E, 0xB8, 0x13))

    private class Running(val session: ScannerSession, val ended: Deferred<LinkLoss>, val job: Job)

    private fun TestScope.run(adapter: SimulatedAdapter, hint: Protocol? = null, canBlocked: Boolean = false): Running {
        val link = executor(adapter)
        val session = ScannerSession(link, hint, canBlocked)
        val ended = CompletableDeferred<LinkLoss>()
        return Running(session, ended, backgroundScope.launch { ended.complete(session.run()) })
    }
    // Limited, so a missing answer fails at once instead of hanging.
    private suspend fun ScannerSession.get(page: Int) =
        withTimeout(200.seconds) { ask(ObdCommands.supportPage(page), Lane.Live) }
    private suspend fun ScannerSession.search() = withTimeout(200.seconds) { findCar() }
    private suspend fun Running.end() = withTimeout(1.seconds) { ended.await() }
    private fun ExchangeResult<*>.car() = assertNotNull(assertIs<ExchangeResult.Replied<*>>(this).exchange.car)
    private fun ExchangeResult<*>.data() = car().answers.associate { it.ecu to assertIs<EcuAnswer.Data<*>>(it).value }

    @Test fun findsTheCarAndDecodesItsFirstReply() = runTest {
        val adapter = adapter()
        val session = run(adapter).session
        assertEquals(CarState.Searching, session.car.value)
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
        assertEquals("1.5", session.firmware?.elmVersion)
        assertEquals(basicSettings + "ATSP0" + "0100" + "ATDPN", adapter.taken())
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
        assertEquals("ATTPA6", adapter.received[basicSettings.size])
    }

    @Test fun aSilentCarIsSearchedTwiceAndCanBeAskedAgain() = runTest {
        val adapter = adapter().apply { car = false }
        val session = run(adapter).session
        session.search()
        assertEquals(CarState.Silent(AdapterError.UnableToConnect), session.car.value)
        assertEquals(basicSettings + "ATSP0" + "0100" + "ATFE" + "0100", adapter.taken())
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
        val asked = currentTime
        val slow = async { running.session.get(0x20) }
        val next = async { running.session.get(0x40) }
        advanceTimeBy(4_900)
        assertEquals("0120", adapter.received.last())
        assertIs<EcuAnswer.Waiting>(slow.await().car().answers.single())
        next.await()
        assertEquals(5_040, currentTime - asked)
        // A lost link does not wait for it.
        val last = async { running.session.get(0x20) }
        advanceTimeBy(100)
        adapter.unplug()
        assertEquals(LinkLoss.Disconnected, running.end())
        assertEquals(LinkLoss.Disconnected, reason(last.await()))
    }

    @Test fun aLateAnswerIsUsed() = runTest {
        val adapter = adapter("0120" to "7E8037F0178\r7E9037F0178")
        val session = run(adapter).session
        session.search()
        val start = currentTime
        val slow = async { session.get(0x20) }
        advanceTimeBy(1_000)
        adapter.says("7E806412080000001\r>")
        advanceTimeBy(1_000)
        assertFalse(slow.isCompleted)
        adapter.says("7E906412000000001\r>")
        assertEquals(mapOf("7E8" to mapOf(0x20 to listOf(0x80, 0, 0, 1)),
            "7E9" to mapOf(0x20 to listOf(0, 0, 0, 1))), slow.await().data())
        // Everyone has answered, so the rest of the five seconds is not needed.
        assertEquals(2_000, currentTime - start)
    }

    @Test fun aLateFirstAnswerFindsTheCar() = runTest {
        val adapter = adapter("0100" to "SEARCHING...\r7E8037F0178", "ATDPN" to "A6")
        val session = run(adapter).session
        advanceTimeBy(3_000)
        adapter.says("7E8064100BE3EB813\r>")
        assertEquals(mapOf("7E8" to page0), session.search().data())
        assertTrue(currentTime < 4_000)
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
        assertEquals(1, adapter.received.count { it == "0100" })
    }

    @Test fun aRestartEndsTheWaitForMoreTime() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val session = run(adapter).session
        session.search()
        adapter.taken()
        val slow = async { session.get(0x20) }
        advanceTimeBy(1_000)
        adapter.says("ELM327 v1.5\r>")
        assertSame(ExchangeResult.Restarted, slow.await())
        assertEquals(CarState.Searching, session.car.value)
        session.get(0x40)
        assertEquals(listOf("0120") + basicSettings, adapter.taken().take(1 + basicSettings.size))
    }

    @Test fun aCarCannotAskForMoreTimeForever() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val running = run(adapter)
        running.session.search()
        backgroundScope.launch { while (true) { delay(1_000); adapter.says("7E8037F0178\r>") } }
        assertEquals(LinkLoss.Flooded, reason(running.session.get(0x20)))
        assertEquals(LinkLoss.Flooded, running.end())
    }

    @Test fun aCarThatStopsAnsweringIsNoticedAndComesBack() = runTest {
        for (silence in listOf("NO DATA", "CAN ERROR")) {
            val adapter = adapter("0120" to "7E806412080000001")
            val session = run(adapter).session
            session.search()
            val answers = adapter.replies.toMap()
            for (page in listOf("0100", "0120")) adapter.replies[page] = SimulatedAdapter.Answer(silence)
            repeat(2) { session.get(0x20) }
            assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
            session.get(0x20)
            assertEquals(CarState.Quiet(Protocol.Can11Fast), session.car.value, silence)
            // Asking for the car really asks it, instead of returning the first reply again.
            adapter.taken()
            assertEquals(emptyList(), session.search().car().answers)
            assertEquals(listOf("0100"), adapter.taken())
            session.get(0x20)
            assertEquals(listOf("0120"), adapter.taken())
            adapter.replies.clear()
            adapter.replies += answers
            assertEquals(1, session.get(0x20).car().answers.size)
            assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
        }
    }

    @Test fun aMissingReadingDoesNotMakeTheCarSilent() = runTest {
        val adapter = adapter()
        val session = run(adapter).session
        session.search()
        adapter.taken()
        repeat(6) { session.get(0x40) }
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
        assertEquals(2, adapter.taken().count { it == "0100" })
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
        assertEquals(basicSettings + "ATFE" + "ATSP0" + "ATRV" + "0100" + "ATDPN" + "0120", adapter.taken())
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

    @Test fun anotherPendingReplyExtendsTheWaitEvenForAdapterReads() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val session = run(adapter).session
        session.search()
        val start = currentTime
        val slow = async { session.get(0x20) }
        val next = async { session.ask(AdapterCommands.voltage, Lane.Live) }
        advanceTimeBy(4_000)
        adapter.says("7E8037F0178\r>")
        advanceTimeBy(4_900)
        assertEquals("0120", adapter.received.last())
        assertIs<EcuAnswer.Waiting>(slow.await().car().answers.single())
        assertIs<ExchangeResult.Replied<*>>(next.await())
        assertEquals(9_020, currentTime - start)
    }

    @Test fun aLateMismatchEndsTheLink() = runTest {
        val adapter = adapter("0120" to "7E8037F0178")
        val running = run(adapter)
        running.session.search()
        val slow = async { running.session.get(0x20) }
        advanceTimeBy(1_000)
        adapter.says("7E806414080000001\r>")
        assertEquals(LinkLoss.Mismatch, reason(slow.await()))
        assertEquals(LinkLoss.Mismatch, running.end())
        assertEquals("0120", adapter.received.last())
    }

    @Test fun adapterTextDoesNotProveACarIsAnswering() = runTest {
        for (noise in listOf("OK", "unrelated text", "7E8", "7E8064100BE")) {
            val session = run(adapter("0100" to noise, "ATDPN" to "A6")).session
            session.search()
            assertIs<CarState.Silent>(session.car.value)
            assertNull(session.lastProtocol)
        }
    }

    @Test fun onlyValidPendingFramesHoldProtocolIdentification() {
        for ((bus, pending) in listOf(
            Protocol.Can11Slow to "7E8 03 7F 01 78 00 00 00 00",
            Protocol.Can29Slow to "18 DA F1 10 03 7F 01 78",
            Protocol.Iso9141 to "48 6B 10 7F 01 78 BB",
            Protocol.KwpSlowStart to "83 F1 10 7F 01 78 7C",
            Protocol.KwpFastStart to "80 F1 10 03 7F 01 78 7C"
        )) {
            val replies = ReadingReplies(null, ObdCommands.firstSupportPage.widths)
            assertEquals(6.seconds, replies.accept(ElmDecoder.decode("0100", pending), 1.seconds))
            assertIs<EcuAnswer.Waiting>(replies.finish(bus).answers.single())
        }
        for (line in listOf("7F0178", "7E8 02 7F 01 78", "48 6B 10 7F 01 78 BA")) {
            val replies = ReadingReplies(null, ObdCommands.firstSupportPage.widths)
            assertNull(replies.accept(ElmDecoder.decode("0100", line), 1.seconds))
        }
    }

    @Test fun aDamagedReplyDoesNotReplaceAConfirmedProtocol() = runTest {
        val adapter = adapter("0120" to "7E8")
        val session = run(adapter).session
        session.search()
        assertIs<EcuAnswer.Damaged>(session.get(0x20).car().answers.single())
        assertEquals(Protocol.Can11Fast, session.lastProtocol)
        assertEquals(CarState.Answering(Protocol.Can11Fast), session.car.value)
    }

    @Test fun pendingBytesInAPositiveBitmapDoNotDelayIdentification() = runTest {
        val adapter = adapter("0100" to "7E8 06 41 00 7F 01 78 00", "ATDPN" to "A6")
        val session = run(adapter).session
        withTimeout(2.seconds) { session.search().data() }
    }

    @Test fun aRepeatedWaitOnlyExtendsThatEcusDeadline() = runTest {
        val adapter = adapter("0120" to "7E8037F0178\r7E9037F0178")
        val session = run(adapter).session
        session.search()
        val start = currentTime
        val slow = async { session.get(0x20) }
        advanceTimeBy(3_000)
        adapter.says("7E8037F0178\r>")
        advanceTimeBy(1_000)
        adapter.says("7E806412080000001\r>")
        val answers = slow.await().car().answers
        assertIs<EcuAnswer.Data<*>>(answers.first())
        assertIs<EcuAnswer.Waiting>(answers.last())
        assertEquals(5_020, currentTime - start)
    }

    @Test fun aPendingFirstReplyDelaysProtocolIdentification() = runTest {
        val adapter = adapter("0100" to "7E8037F0178", "ATDPN" to "A6")
        val session = run(adapter).session
        advanceTimeBy(4_000)
        assertEquals("0100", adapter.received.last())
        adapter.says("7E8037F0178\r>")
        advanceTimeBy(4_900)
        assertEquals("0100", adapter.received.last())
        assertIs<EcuAnswer.Waiting>(session.search().car().answers.single())
        assertEquals("ATDPN", adapter.received.last())
    }

    @Test fun aSearchAlreadyInProgressIsShared() = runTest {
        val adapter = adapter().apply { car = false }
        val session = run(adapter).session
        advanceTimeBy(1_000)
        session.search()
        assertEquals(2, adapter.received.count { it == "0100" })
    }

    @Test fun aRestartDoesNotReadTheSamePageTwice() = runTest {
        val adapter = adapter()
        val session = run(adapter).session
        session.search()
        adapter.taken()
        adapter.says("ELM327 v1.5\r>")
        runCurrent()
        assertEquals(mapOf("7E8" to page0), session.get(0).data())
        assertEquals(1, adapter.received.count { it == "0100" })
        session.get(0)
        assertEquals(2, adapter.received.count { it == "0100" })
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

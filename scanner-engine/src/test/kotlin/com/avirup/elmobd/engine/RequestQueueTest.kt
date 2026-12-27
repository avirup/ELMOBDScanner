package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class RequestQueueTest {
    private class Setup(val adapter: SimulatedAdapter, val link: CommandExecutor, val queue: RequestQueue, val serving: Deferred<LinkLoss>)

    private fun TestScope.setup(change: SimulatedAdapter.() -> Unit = {}): Setup {
        val adapter = SimulatedAdapter(backgroundScope).apply(change)
        val link = CommandExecutor(adapter.transport(), backgroundScope, testTimeSource).also { it.start() }
        val queue = RequestQueue()
        return Setup(adapter, link, queue, backgroundScope.async { queue.serve(link.lost) { link.execute(it) } })
    }

    // Distinct harmless requests. The simulated car answers NO DATA after 20 ms.
    private fun page(number: Int) = ObdCommands.supportPage(number * 0x20)
    private fun <T> ExchangeResult<T>.value() = assertIs<ExchangeResult.Replied<T>>(this).exchange.value
    private fun reason(result: ExchangeResult<*>) = assertIs<ExchangeResult.LinkLost>(result).reason

    @Test fun bothLanesTakeTurnsAndKeepTheirOrder() = runTest {
        val s = setup()
        val asked = (1..5).map { i -> launch { s.queue.ask(page(i), if (i <= 3) Lane.Discovery else Lane.Live) } }
        asked.joinAll()
        assertEquals(listOf("0180", "0120", "01A0", "0140", "0160"), s.adapter.received)
        assertEquals(100, currentTime)
    }

    // Each asks again only after its answer, as discovery and live readings really do.
    @Test fun neitherSideStarvesTheOther() = runTest {
        val s = setup()
        val live = (4..7).map { i -> launch { while (true) s.queue.ask(page(i), Lane.Live) } }
        runCurrent()
        for (i in 1..3) s.queue.ask(page(i), Lane.Discovery)
        live.forEach { it.cancel() }
        assertEquals(listOf("0180", "0120", "01A0", "0140", "01C0", "0160"), s.adapter.received.take(6))
    }

    @Test fun equalWaitingRequestsAreSentOnce() = runTest {
        val s = setup()
        launch { s.queue.ask(page(1), Lane.Live) }
        runCurrent()
        val answers = listOf(async { s.queue.ask(AdapterCommands.voltage, Lane.Live) },
            async { s.queue.ask(AdapterCommands.voltage, Lane.Discovery) }, async { s.queue.ask(AdapterCommands.voltage, Lane.Live) })
        val results = answers.awaitAll()
        assertEquals(listOf(12.4, 12.4, 12.4), results.map { it.value() })
        results.forEach { assertSame(results.first(), it) }
        assertEquals(listOf("0120", "ATRV"), s.adapter.received)
        // Each caller gets its own command back.
        val pair = listOf(page(2), page(2))
        val shared = pair.map { async { s.queue.ask(it, Lane.Live) } }.awaitAll()
        for (i in 0..1) assertSame(pair[i], assertIs<ExchangeResult.Replied<ElmReply>>(shared[i]).exchange.command)
        // A request that comes after the reply is a new one.
        s.queue.ask(AdapterCommands.voltage, Lane.Live)
        assertEquals(listOf("0120", "ATRV", "0140", "ATRV"), s.adapter.received)
    }

    @Test fun theProtocolSearchKeepsItsOwnTimeLimit() = runTest {
        val s = setup()
        listOf(async { s.queue.ask(ObdCommands.supportPage(0), Lane.Live) },
            async { s.queue.ask(ObdCommands.firstSupportPage, Lane.Live) }).awaitAll()
        assertEquals(listOf("0100", "0100"), s.adapter.received)
    }

    @Test fun aCancelledRequestIsNeverSentWhileItWaits() = runTest {
        val s = setup()
        launch { s.queue.ask(page(1), Lane.Live) }
        val dropped = launch { s.queue.ask(page(2), Lane.Live) }
        val shared = launch { s.queue.ask(page(3), Lane.Live) }
        val other = async { s.queue.ask(page(3), Lane.Live) }
        runCurrent()
        dropped.cancel()
        // Someone else still wants this one.
        shared.cancel()
        other.await().value()
        s.queue.ask(page(4), Lane.Live)
        assertEquals(listOf("0120", "0160", "0180"), s.adapter.received)
    }

    @Test fun cancellingARunningRequestKeepsTheLink() = runTest {
        val s = setup()
        val screen = launch { s.queue.ask(ObdCommands.firstSupportPage, Lane.Live) }
        advanceTimeBy(50)
        screen.cancelAndJoin()
        assertEquals(50, currentTime)
        assertEquals(12.4, s.queue.ask(AdapterCommands.voltage, Lane.Live).value())
        assertEquals(listOf("0100", "ATRV"), s.adapter.received)
        assertFalse(s.link.lost.isCompleted)
    }

    @Test fun aLostPromptEndsEveryWaitingRequest() = runTest {
        val s = setup { silent += "0120" }
        val stuck = async { s.queue.ask(page(1), Lane.Live) }
        runCurrent()
        val waiting = listOf(Lane.Live, Lane.Discovery).map { async { s.queue.ask(page(2), it) } }
        assertIs<ExchangeResult.TimedOut>(stuck.await())
        for (answer in waiting.awaitAll()) assertEquals(LinkLoss.NoPrompt, reason(answer))
        assertEquals(LinkLoss.NoPrompt, s.serving.await())
        // Answered at once, and nothing is sent.
        val before = currentTime
        assertEquals(LinkLoss.NoPrompt, reason(withTimeout(1.seconds) { s.queue.ask(page(3), Lane.Live) }))
        assertEquals(before, currentTime)
        assertEquals(listOf("0120"), s.adapter.received)
    }

    @Test fun aLinkLostWhileIdleEndsTheQueue() = runTest {
        val s = setup()
        s.queue.ask(page(1), Lane.Live)
        runCurrent()
        assertFalse(s.serving.isCompleted)
        s.adapter.unplug()
        assertEquals(LinkLoss.Disconnected, withTimeout(1.seconds) { s.serving.await() })
    }

    @Test fun nobodyWaitsForeverWhenServingIsCancelled() = runTest {
        val s = setup()
        val asked = listOf(page(1), page(2)).map { async { s.queue.ask(it, Lane.Live) } }
        runCurrent()
        s.serving.cancel()
        for (answer in withTimeout(1.seconds) { asked.awaitAll() }) assertNotEquals(LinkLoss.NoPrompt, reason(answer))
        assertIs<ExchangeResult.LinkLost>(withTimeout(1.seconds) { s.queue.ask(page(3), Lane.Live) })
    }

    @Test fun settingsAndResetsKeepTheirPlaceBetweenReads() = runTest {
        val queue = RequestQueue()
        val lost = CompletableDeferred<LinkLoss>()
        val requests = listOf(
            AdapterCommands.voltage, AdapterCommands.automaticProtocol, AdapterCommands.protocolHint('6'),
            AdapterCommands.automaticProtocol, AdapterCommands.voltage, AdapterCommands.reset, AdapterCommands.reset
        )
        val asked = requests.mapIndexed { i, command ->
            async(start = CoroutineStart.UNDISPATCHED) {
                queue.ask(command, if (i == 0) Lane.Discovery else Lane.Live)
            }
        }
        val sent = mutableListOf<String>()
        val worker = backgroundScope.async {
            queue.serve(lost) { sent += it.wire; ExchangeResult.Restarted(false) }
        }
        asked.awaitAll()
        assertEquals(requests.map { it.wire }, sent)
        lost.complete(LinkLoss.Disconnected)
        worker.await()
    }

    @Test fun cancellationTakesEffectBeforeTheCallerRunsAgain() = runTest {
        val queue = RequestQueue()
        val lost = CompletableDeferred<LinkLoss>()
        val dropped = launch(start = CoroutineStart.UNDISPATCHED) { queue.ask(page(1), Lane.Live) }
        dropped.cancel()
        val worker = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            queue.serve(lost) { fail("Cancelled command sent") }
        }
        lost.complete(LinkLoss.Disconnected)
        worker.await()
    }

    @Test fun lossReleasesWaitersWhileTheOnlyWorkerFinishes() = runTest {
        val queue = RequestQueue()
        val lost = CompletableDeferred<LinkLoss>()
        val release = CompletableDeferred<Unit>()
        val restarted = ExchangeResult.Restarted(false)
        val worker = backgroundScope.async {
            queue.serve(lost) { release.await(); restarted }
        }
        val running = async { queue.ask(page(1), Lane.Live) }
        runCurrent()
        val waiting = async { queue.ask(page(2), Lane.Discovery) }
        runCurrent()
        assertFailsWith<IllegalStateException> { queue.serve(lost) { fail("Second worker") } }
        lost.complete(LinkLoss.Disconnected)
        runCurrent()
        assertTrue(waiting.isCompleted)
        assertEquals(LinkLoss.Disconnected, reason(waiting.await()))
        assertEquals(LinkLoss.Disconnected, reason(queue.ask(page(3), Lane.Live)))
        assertFalse(running.isCompleted)
        release.complete(Unit)
        assertSame(restarted, running.await())
        assertEquals(LinkLoss.Disconnected, worker.await())
    }

    @Test fun failedOrCancelledLossSignalsStillCloseTheQueue() = runTest {
        for (cancel in listOf(true, false)) {
            val queue = RequestQueue()
            val lost = CompletableDeferred<LinkLoss>()
            val pending = async(start = CoroutineStart.UNDISPATCHED) { queue.ask(page(1), Lane.Live) }
            if (cancel) lost.cancel() else lost.completeExceptionally(IllegalStateException())
            assertEquals(LinkLoss.ClosedByApp, queue.serve(lost) { fail("Sent after closure") })
            assertEquals(LinkLoss.ClosedByApp, reason(pending.await()))
            assertEquals(LinkLoss.ClosedByApp, reason(queue.ask(page(2), Lane.Live)))
        }
    }

    @Test fun workerFailureClosesRunningAndPendingRequests() = runTest {
        val queue = RequestQueue()
        val asked = (1..2).map { async(start = CoroutineStart.UNDISPATCHED) { queue.ask(page(it), Lane.Live) } }
        assertFailsWith<IllegalStateException> {
            queue.serve(CompletableDeferred()) { error("Executor failed") }
        }
        asked.awaitAll().forEach { assertEquals(LinkLoss.ClosedByApp, reason(it)) }
    }

    @Test fun everyoneGetsAnAnswerFromManyThreads() = runTest {
        val s = setup()
        val answers = withContext(Dispatchers.Default) {
            val queue = RequestQueue()
            val lost = CompletableDeferred<LinkLoss>()
            val serving = launch { queue.serve(lost) { ExchangeResult.Restarted(false) } }
            val asked = (1..2000).map { i -> async { queue.ask(page(i % 8), Lane.entries[i % 2]) } }
            asked.take(1500).awaitAll()
            lost.complete(LinkLoss.Disconnected)
            withTimeout(20.seconds) { asked.awaitAll().also { serving.join() } }
        }
        assertEquals(2000, answers.size)
        assertTrue(s.adapter.received.isEmpty())
    }
}

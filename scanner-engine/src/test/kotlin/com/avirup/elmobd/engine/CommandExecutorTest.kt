package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class CommandExecutorTest {
    private fun TestScope.connect(adapter: SimulatedAdapter, log: MutableList<WireEvent> = mutableListOf()) =
        executor(adapter) { log += it }
    // Limited, so a missing announcement fails at once instead of hanging.
    private suspend fun CommandExecutor.loss() = withTimeout(1.seconds) { lost.await() }
    private fun <T> ExchangeResult<T>.exchange() = assertIs<ExchangeResult.Replied<T>>(this).exchange

    @Test fun pairsEachReplyWithItsCommand() = runTest {
        val link = connect(SimulatedAdapter(backgroundScope))
        assertEquals("1.5", link.execute(AdapterCommands.identify).exchange().value?.elmVersion)
        assertEquals(12.4, link.execute(AdapterCommands.voltage).exchange().value)
        assertEquals(20.milliseconds, link.execute(AdapterCommands.voltage).exchange().latency)
    }

    @Test fun aFailedLogCallbackLeavesTheExchangeIntact() = runTest {
        val link = executor(adapter()) { error("Log full") }
        assertEquals(12.4, link.execute(AdapterCommands.voltage).exchange().value)
        assertFalse(link.lost.isCompleted)
    }

    @Test fun sendsOneCommandAtATime() = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        val link = connect(adapter)
        val results = (1..5).map { async { link.execute(AdapterCommands.identify) } }.awaitAll()
        assertTrue(results.all { it.exchange().value?.text == "ELM327 v1.5" })
        assertEquals(100, currentTime)
    }

    @Test fun nothingFollowsALostPrompt() = runTest {
        val adapter = SimulatedAdapter(backgroundScope).apply { silent += "ATI" }
        val link = connect(adapter)
        assertIs<ExchangeResult.TimedOut>(link.execute(AdapterCommands.identify))
        assertEquals(5000, currentTime)
        assertEquals(LinkLoss.NoPrompt, reason(link.execute(AdapterCommands.voltage)))
        assertEquals(listOf("ATI"), adapter.received)
    }

    @Test fun nothingFollowsACancelledCommand() = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        val link = connect(adapter)
        val job = launch { link.execute(ObdCommands.firstSupportPage) }
        advanceTimeBy(50)
        job.cancelAndJoin()
        assertEquals(LinkLoss.Abandoned, reason(link.execute(AdapterCommands.identify)))
    }

    @Test fun interruptReturnsThePromptEarly() = runTest {
        val link = connect(SimulatedAdapter(backgroundScope))
        val stopped = link.executeInterrupted(ObdCommands.firstSupportPage, 150.milliseconds).exchange()
        assertTrue(stopped.interrupted)
        assertEquals(AdapterError.Stopped, stopped.reply.error)
        assertEquals("ELM327 v1.5", link.execute(AdapterCommands.identify).exchange().value?.text)
    }

    @Test fun ignoresLeftoverPrompts() = runTest {
        val log = mutableListOf<WireEvent>()
        val adapter = SimulatedAdapter(backgroundScope).apply { echo = false; replies["ATI"] = SimulatedAdapter.Answer("\r>ELM327 v2.1") }
        val link = connect(adapter, log)
        assertEquals("ELM327 v2.1", link.execute(AdapterCommands.identify).exchange().value?.text)
        assertTrue(log.any { it.kind == WireEvent.Kind.Stray })
    }

    @Test fun reportsALostLink() = runTest {
        val incoming = Channel<ByteArray>()
        val link = CommandExecutor(object : Transport {
            override suspend fun open() = Unit
            override suspend fun write(bytes: ByteArray) { backgroundScope.launch { delay(100); incoming.close() } }
            override suspend fun read() = incoming.receiveCatching().getOrNull() ?: throw IOException("Adapter unplugged")
            override fun close() = Unit
        }, backgroundScope, testTimeSource).also { it.start() }
        assertEquals(ExchangeResult.LinkLost(LinkLoss.Disconnected, "Adapter unplugged"), link.execute(AdapterCommands.identify))
        assertEquals(LinkLoss.Disconnected, link.loss())
    }

    @Test fun aBlockedWriteAlsoTimesOut() = runTest {
        val link = CommandExecutor(object : Transport {
            override suspend fun open() = Unit
            override suspend fun write(bytes: ByteArray) = awaitCancellation()
            override suspend fun read(): ByteArray? = awaitCancellation()
            override fun close() = Unit
        }, backgroundScope, testTimeSource).also { it.start() }
        assertIs<ExchangeResult.TimedOut>(link.execute(AdapterCommands.identify))
        assertEquals(5.seconds.inWholeMilliseconds, currentTime)
    }

    @Test fun announcesALostLinkWhileNothingIsAsked() = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        val link = connect(adapter)
        link.execute(AdapterCommands.identify)
        runCurrent()
        assertFalse(link.lost.isCompleted)
        val before = currentTime
        adapter.unplug()
        assertEquals(LinkLoss.Disconnected, link.loss())
        assertEquals(before, currentTime)
    }

    @Test fun saysWhyTheLinkWasLost() = runTest {
        val silent = connect(SimulatedAdapter(backgroundScope).apply { this.silent += "ATI" })
        silent.execute(AdapterCommands.identify)
        assertEquals(LinkLoss.NoPrompt, silent.loss())

        val cancelled = connect(SimulatedAdapter(backgroundScope))
        val job = launch { cancelled.execute(ObdCommands.firstSupportPage) }
        advanceTimeBy(50)
        job.cancelAndJoin()
        assertEquals(LinkLoss.Abandoned, cancelled.loss())

        val noisy = SimulatedAdapter(backgroundScope)
        val flooded = connect(noisy)
        noisy.says("x\r>".repeat(40))
        assertEquals(LinkLoss.Flooded, flooded.loss())
        assertEquals(LinkLoss.Flooded, assertIs<ExchangeResult.LinkLost>(flooded.execute(AdapterCommands.identify)).reason)
        assertTrue(noisy.received.isEmpty())
    }

    @Test fun closingDuringARequestIsNotAFault() = runTest {
        val link = connect(SimulatedAdapter(backgroundScope))
        val asked = async { link.execute(ObdCommands.firstSupportPage) }
        advanceTimeBy(50)
        link.close()
        assertEquals(LinkLoss.ClosedByApp, assertIs<ExchangeResult.LinkLost>(asked.await()).reason)
        assertEquals(LinkLoss.ClosedByApp, link.loss())
    }

    @Test fun anAdapterThatFallsAsleepEndsTheLink() = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        val link = connect(adapter)
        // No prompt follows, and the text can arrive in pieces.
        adapter.says("\r!LP AL")
        runCurrent()
        assertFalse(link.lost.isCompleted)
        adapter.says("ERT\r")
        assertEquals(LinkLoss.Asleep, link.loss())
        assertEquals(LinkLoss.Asleep, assertIs<ExchangeResult.LinkLost>(link.execute(AdapterCommands.identify)).reason)
        assertTrue(adapter.received.isEmpty())
    }

    @Test fun aGoodReplyBeforeTheSleepWarningCounts() = runTest {
        val adapter = SimulatedAdapter(backgroundScope).apply { replies["ATRV"] = SimulatedAdapter.Answer("12.4V\r\r>LP ALERT\r") }
        val link = connect(adapter)
        assertEquals(12.4, link.execute(AdapterCommands.voltage).exchange().value)
        assertEquals(LinkLoss.Asleep, link.loss())
    }

    @Test fun anEarlySleepWarningChangesNothing() = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        val link = connect(adapter)
        adapter.says("ACT ALERT\r")
        runCurrent()
        assertEquals(12.4, link.execute(AdapterCommands.voltage).exchange().value)
        // With a prompt, it must not count as the answer.
        adapter.echo = false
        val asked = async { link.execute(AdapterCommands.voltage) }
        runCurrent()
        adapter.says("ACT ALERT\r\r>")
        assertEquals(12.4, asked.await().exchange().value)
        assertFalse(link.lost.isCompleted)
    }

    @Test fun aRestartBetweenCommandsIsReportedBeforeAnythingIsSent() = runTest {
        for (text in listOf("LV RESET", "ELM327 v1.5", "ERR94")) {
            val adapter = SimulatedAdapter(backgroundScope)
            val link = connect(adapter)
            adapter.says("\r$text\r\r>")
            runCurrent()
            assertIs<ExchangeResult.Restarted>(link.execute(ObdCommands.supportPage(0)), text)
            assertTrue(adapter.received.isEmpty())
            assertEquals("ELM327 v1.5", link.execute(AdapterCommands.identify).exchange().value?.text)
        }
    }

    @Test fun aRequestWaitsLessOnceTheProtocolIsKnown() = runTest {
        val link = connect(SimulatedAdapter(backgroundScope).apply { silent += "0100" })
        assertIs<ExchangeResult.TimedOut>(link.execute(ObdCommands.supportPage(0)))
        assertEquals(8000, currentTime)
    }

    @Test fun splitsBytesAtThePrompt() {
        val reader = PromptReader()
        assertEquals(emptyList(), reader.feed("ELM".toByteArray()))
        assertEquals(listOf("ELM327\r", "OK"), reader.feed("327\r>OK>par".toByteArray()))
        assertEquals(listOf("part"), reader.feed("t>".toByteArray()))
        assertFailsWith<IOException> { PromptReader(4).feed("12345".toByteArray()) }
    }
}

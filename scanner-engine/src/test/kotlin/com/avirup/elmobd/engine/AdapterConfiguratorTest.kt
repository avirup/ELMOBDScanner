package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class AdapterConfiguratorTest {
    private val basics = listOf("ATE0", "ATI", "ATL0", "ATS0", "ATH1", "ATM0")
    private val refused = SimulatedAdapter.Answer("?")

    private fun TestScope.connect(adapter: SimulatedAdapter, canBlocked: Boolean = false) = AdapterConfigurator(
        CommandExecutor(adapter.transport(), backgroundScope, testTimeSource).also { it.start() }, canBlocked)
    private fun TestScope.adapter() = SimulatedAdapter(backgroundScope)
    // Limited, so an endless loop fails at once instead of hanging.
    private suspend fun AdapterConfigurator.setUp(hint: Protocol? = null) = withTimeout(60.seconds) { prepare(hint) }
    private fun SimulatedAdapter.taken() = received.toList().also { received.clear() }

    @Test fun preparesANewConnectionInOrder() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        assertEquals(Setup.Ready(newSearch = true), setup.setUp())
        assertEquals(basics + "ATSP0", adapter.taken())
        assertEquals(Firmware("ELM327 v1.5", "1.5"), setup.firmware)
    }

    @Test fun sendsOnlyWhatIsMissing() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        setup.setUp()
        adapter.taken()
        assertEquals(Setup.Ready(newSearch = false), setup.setUp())
        assertEquals(emptyList(), adapter.taken())
        assertEquals(Setup.Ready(newSearch = true), setup.setUp(Protocol.Can11Fast))
        assertEquals(Setup.Ready(newSearch = false), setup.setUp(Protocol.Can11Fast))
        assertEquals(Setup.Ready(newSearch = true), setup.setUp())
        assertEquals(listOf("ATTPA6", "ATSP0"), adapter.taken())
    }

    @Test fun aNewConnectionSendsEverythingAgain() = runTest {
        val adapter = adapter()
        connect(adapter).setUp()
        adapter.taken()
        connect(adapter).setUp(Protocol.KwpSlowStart)
        assertEquals(basics + "ATTPA4", adapter.taken())
    }

    @Test fun aRequestedResetSendsEverythingAgain() = runTest {
        // Some cheap adapters come back without their start-up text.
        for (text in listOf("\r\rELM327 v1.5", "OK")) {
            val adapter = adapter()
            val setup = connect(adapter)
            setup.setUp()
            adapter.replies["ATZ"] = SimulatedAdapter.Answer(text)
            setup.execute(AdapterCommands.reset)
            adapter.taken()
            assertEquals(Setup.Ready(newSearch = true), setup.setUp())
            assertEquals(basics + "ATSP0", adapter.taken(), text)
        }
    }

    @Test fun faultsBetweenCommandsAreForgottenBeforeTheSearch() = runTest {
        for ((text, extra) in listOf("ELM327 v1.5" to emptyList(), "LV RESET" to listOf("ATFE"), "ERR94" to listOf("ATFE"))) {
            val adapter = adapter()
            val setup = connect(adapter)
            setup.setUp()
            adapter.taken()
            adapter.says("\r\r$text\r\r>")
            runCurrent()
            assertIs<ExchangeResult.Restarted>(setup.execute(ObdCommands.supportPage(0)))
            assertEquals(extra.isNotEmpty(), setup.canBlocked)
            setup.setUp()
            assertEquals(basics + extra + "ATSP0", adapter.taken(), text)
            assertFalse(setup.canBlocked)
        }
    }

    @Test fun aFaultInACarReplyOutlivesTheConnectionAndAReset() = runTest {
        val adapter = adapter()
        val first = connect(adapter)
        first.setUp()
        adapter.replies["0100"] = SimulatedAdapter.Answer("SEARCHING...ERR94")
        first.execute(ObdCommands.firstSupportPage)
        first.execute(AdapterCommands.reset)
        assertTrue(first.canBlocked)
        adapter.taken()
        connect(adapter, first.canBlocked).setUp()
        assertEquals(basics + "ATFE" + "ATSP0", adapter.taken())
    }

    @Test fun aHintIsNeverSentWhileTheMemoryMayBeOn() = runTest {
        val adapter = adapter().apply { replies["ATM0"] = refused }
        val setup = connect(adapter)
        assertEquals(Setup.Ready(newSearch = true), setup.setUp(Protocol.Can11Fast))
        assertEquals(basics + "ATM0" + "ATSP0", adapter.taken())
    }

    @Test fun refusedSettingsDoNotStopTheSetup() = runTest {
        val optional = listOf("ATE0", "ATI", "ATL0", "ATS0", "ATTPA6", "ATSP0", "ATFE")
        val adapter = adapter().apply { optional.forEach { replies[it] = refused } }
        val setup = connect(adapter, canBlocked = true)
        assertEquals(Setup.Ready(newSearch = true), setup.setUp(Protocol.Can11Fast))
        assertNull(setup.firmware)
        optional.forEach { wire -> assertEquals(2, adapter.received.count { it == wire }, wire) }
        adapter.taken()
        assertEquals(Setup.Ready(newSearch = false), setup.setUp(Protocol.Can11Fast))
        assertEquals(emptyList(), adapter.taken())
    }

    @Test fun anAdapterWithoutHeadersIsNotUsed() = runTest {
        val adapter = adapter().apply { replies["ATH1"] = refused }
        val setup = connect(adapter)
        repeat(2) { assertEquals(Setup.HeadersRefused, setup.setUp()) }
        assertFalse("ATSP0" in adapter.received)
    }

    @Test fun aBusyAdapterDoesNotPutRepliesOutOfStep() = runTest {
        val adapter = adapter()
        val transport = adapter.transport()
        val link = CommandExecutor(transport, backgroundScope, testTimeSource).also { it.start() }
        // Left running by an earlier connection.
        transport.write("0100\r".toByteArray())
        runCurrent()
        val setup = AdapterConfigurator(link)
        assertEquals(Setup.Ready(newSearch = true), setup.setUp())
        assertEquals("1.5", setup.firmware?.elmVersion)
        assertEquals(listOf("0100", "TE0", "ATE0") + basics.drop(1) + "ATSP0", adapter.taken())
        assertEquals(12.4, assertIs<ExchangeResult.Replied<Double?>>(setup.execute(AdapterCommands.voltage)).exchange.value)
    }

    @Test fun aRestartDuringSetupStartsItAgain() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        adapter.replies["ATH1"] = SimulatedAdapter.Answer("LV RESET")
        val done = async { setup.setUp() }
        advanceTimeBy(300)
        adapter.replies.clear()
        assertEquals(Setup.Ready(newSearch = true), done.await())
        assertEquals(basics.take(5) + basics + "ATFE" + "ATSP0", adapter.taken())
    }

    @Test fun anAdapterThatKeepsRestartingIsGivenUp() = runTest {
        val adapter = adapter().apply { replies["ATH1"] = SimulatedAdapter.Answer("LV RESET") }
        assertEquals(Setup.KeepsRestarting, connect(adapter).setUp())
        assertEquals(4, adapter.received.count { it == "ATH1" })
    }

    @Test fun cachedSetupChecksForIdleRestartsAndDropsStaleFirmware() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        setup.setUp()
        assertNotNull(setup.firmware)
        adapter.taken()
        adapter.replies["ATI"] = refused
        adapter.says("ELM327 v1.5\r>")
        runCurrent()
        assertEquals(Setup.Ready(true), setup.setUp())
        assertNull(setup.firmware)
        assertEquals(basics.take(2) + "ATI" + basics.drop(2) + "ATSP0", adapter.taken())
    }

    @Test fun restartClearsAnEarlierHeaderRefusal() = runTest {
        val adapter = adapter().apply { replies["ATH1"] = refused }
        val setup = connect(adapter)
        assertEquals(Setup.HeadersRefused, setup.setUp())
        adapter.replies.clear()
        adapter.says("LV RESET\r>")
        runCurrent()
        assertEquals(Setup.Ready(true), setup.setUp())
        assertFalse(setup.canBlocked)
    }

    @Test fun aFaultBeforeDisconnectSurvivesWithoutAnotherRequest() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        setup.setUp()
        adapter.taken()
        adapter.says("SEARCHING...err94\r>")
        adapter.unplug()
        runCurrent()
        assertTrue(setup.canBlocked)
        val lost = assertIs<Setup.Lost>(setup.setUp())
        assertEquals(LinkLoss.Disconnected, assertIs<ExchangeResult.LinkLost>(lost.result).reason)
        assertTrue(adapter.received.isEmpty())
        connect(adapter, setup.canBlocked).setUp()
        assertEquals(basics + "ATFE" + "ATSP0", adapter.taken())
    }

    @Test fun aRefusedFaultClearCarriesOverToTheNextConnection() = runTest {
        val adapter = adapter().apply { replies["ATFE"] = refused }
        val setup = connect(adapter, canBlocked = true)
        setup.setUp()
        setup.setUp()
        assertTrue(setup.canBlocked)
        assertEquals(2, adapter.taken().count { it == "ATFE" })
        adapter.replies.clear()
        val next = connect(adapter, setup.canBlocked)
        next.setUp()
        assertFalse(next.canBlocked)
        assertEquals(basics + "ATFE" + "ATSP0", adapter.taken())
    }

    @Test fun directSettingsCannotBypassPreparation() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        assertFailsWith<IllegalArgumentException> { setup.execute(AdapterCommands.protocolHint('6')) }
        assertFailsWith<IllegalArgumentException> { setup.execute(AdapterCommands.forgetFaults) }
        assertTrue(adapter.received.isEmpty())
    }

    @Test fun aSecondStoppedReplyStillGetsTimeToSettle() = runTest {
        val adapter = adapter().apply { replies["ATE0"] = SimulatedAdapter.Answer("STOPPED") }
        val setup = connect(adapter)
        val done = async { setup.setUp() }
        advanceTimeBy(600)
        assertEquals(listOf("ATE0", "ATE0"), adapter.received)
        assertEquals(Setup.Ready(true), done.await())
    }

    @Test fun anIdleDisconnectInvalidatesReady() = runTest {
        val adapter = adapter()
        val setup = connect(adapter)
        setup.setUp()
        adapter.says("description containing ERR94\r>")
        adapter.unplug()
        runCurrent()
        assertFalse(setup.canBlocked)
        assertIs<Setup.Lost>(setup.setUp())
    }

    @Test fun aLostLinkEndsTheSetup() = runTest {
        val adapter = adapter().apply { silent += "ATS0" }
        val lost = assertIs<Setup.Lost>(connect(adapter).setUp())
        assertIs<ExchangeResult.TimedOut>(lost.result)
        assertEquals("ATS0", adapter.received.last())
    }
}

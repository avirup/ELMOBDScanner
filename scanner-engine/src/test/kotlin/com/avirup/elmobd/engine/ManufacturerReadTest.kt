package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ManufacturerReadTest {
    private val idle = ObdCommands.manufacturer(Protocol.Can11Fast, "7E8", RequestItem(0x21, 1), 2)
    private val wide = ObdCommands.manufacturer(Protocol.Can11Fast, "7E8", RequestItem(0x22, 0x0102), 1)
    private val rpm = ObdCommands.readings(listOf(0x0C))
    private val replies = arrayOf("2101" to "7E80461011234", "010C" to "7E804410C1AF8", "220102" to "7E80462010255")

    private suspend fun TestScope.session(adapter: SimulatedAdapter) = ScannerSession(executor(adapter)).also {
        backgroundScope.launch { it.run() }
        it.findCar()
        adapter.taken()
    }
    private suspend fun ScannerSession.live(command: ReadCommand<ElmReply>) = ask(command, Lane.Live)
    private fun ExchangeResult<*>.data() =
        assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(assertIs<ExchangeResult.Replied<*>>(this).exchange.car?.answers?.single()).value

    @Test fun theAddressIsSentOnlyWhenItChanges() = runTest {
        val adapter = adapter(*replies)
        val session = session(adapter)
        assertEquals(listOf(0x12, 0x34), session.live(idle).data()[1])
        assertEquals(listOf(0x55), session.live(wide).data()[0x0102])
        session.live(rpm).data()
        session.live(rpm).data()
        session.live(idle).data()
        assertEquals(listOf("ATSH7E0", "2101", "220102", "ATSH7DF", "010C", "010C", "ATSH7E0", "2101"), adapter.taken())
    }

    @Test fun aLongAddressIsWorkedOutToo() = runTest {
        val adapter = adapter("0100" to "18DAF110064100BE3EB813", "ATDPN" to "A7", "2101" to "18DAF1100461011234",
            "010C" to "18DAF11004410C1AF8")
        val session = session(adapter)
        session.live(ObdCommands.manufacturer(Protocol.Can29Fast, "18DAF110", RequestItem(0x21, 1), 2)).data()
        session.live(rpm).data()
        assertEquals(listOf("ATSHDA10F1", "2101", "ATSHDB33F1", "010C"), adapter.taken())
    }

    @Test fun twoEcusCanUseTheSameRequest() = runTest {
        val adapter = adapter("0100" to "7E806410000100000\r7E906410000100000", "ATDPN" to "A6")
        adapter.addressed["ATSH7E0" to "2101"] = SimulatedAdapter.Answer("7E80461011234")
        adapter.addressed["ATSH7E1" to "2101"] = SimulatedAdapter.Answer("7E90461015678")
        val session = session(adapter)
        val other = ObdCommands.manufacturer(Protocol.Can11Fast, "7E9", RequestItem(0x21, 1), 2)
        assertFalse(idle.sharesReply(other))
        assertEquals(listOf(0x12, 0x34), session.live(idle).data()[1])
        assertEquals(listOf(0x56, 0x78), session.live(other).data()[1])
    }

    @Test fun nothingIsSentToAnEcuOfAnotherProtocol() = runTest {
        val adapter = adapter(*replies)
        val session = session(adapter)
        val other = ObdCommands.manufacturer(Protocol.Can29Fast, "18DAF110", RequestItem(0x21, 1), 2)
        assertSame(ExchangeResult.Unavailable, session.live(other))
        assertEquals(emptyList(), adapter.taken())
        val old = adapter("0100" to "48 6B 10 41 00 BE 3E B8 11 C9", "ATDPN" to "A3")
        val serial = session(old)
        assertSame(ExchangeResult.Unavailable, serial.live(idle))
        assertSame(ExchangeResult.Impossible, serial.live(ObdCommands.readings(listOf(4, 5))))
        assertEquals(emptyList(), old.taken())
    }

    @Test fun aRefusedAddressSendsNoRequest() = runTest {
        val adapter = adapter(*replies, "ATSH7E0" to "?")
        val session = session(adapter)
        repeat(2) { assertSame(ExchangeResult.Impossible, session.live(idle)) }
        session.live(rpm).data()
        assertEquals(listOf("ATSH7E0", "ATSH7E0", "010C"), adapter.taken())
    }

    // Otherwise a standard request would still reach only one ECU.
    @Test fun anAddressThatCannotBeUndoneRestartsTheAdapter() = runTest {
        val adapter = adapter(*replies, "ATSH7DF" to "?")
        val session = session(adapter)
        session.live(idle).data()
        assertSame(ExchangeResult.Restarted, session.live(rpm))
        session.live(rpm).data()
        val sent = adapter.taken()
        assertEquals(listOf("ATSH7E0", "2101", "ATSH7DF", "ATSH7DF", "ATZ", "ATE0"), sent.take(6))
        assertEquals("010C", sent.last())
        assertEquals(2, sent.count { it == "ATSH7DF" })
    }

    @Test fun aRestartForgetsTheAddress() = runTest {
        val adapter = adapter(*replies)
        val session = session(adapter)
        session.live(idle).data()
        adapter.says("ELM327 v1.5\r>")
        runCurrent()
        adapter.taken()
        while (session.live(idle).restarted) delay(1)
        val sent = adapter.taken()
        assertTrue("ATE0" in sent)
        assertEquals(listOf("ATSH7E0", "2101"), sent.takeLast(2))
    }

    @Test fun aSearchAlwaysAsksEveryEcu() = runTest {
        val adapter = adapter(*replies, "2101" to "UNABLE TO CONNECT")
        val session = session(adapter)
        session.live(idle)
        assertIs<CarState.Silent>(session.car.value)
        session.findCar()
        assertEquals(listOf("ATSH7E0", "2101", "ATSH7DF", "0100"), adapter.taken().take(4))
    }

    @Test fun aRefusalAndAWrongLengthStayApart() = runTest {
        val adapter = adapter("2101" to "7E8037F2112", "220102" to "7E8056201025566")
        val session = session(adapter)
        val refused = assertIs<EcuAnswer.Refused>(assertIs<ExchangeResult.Replied<*>>(session.live(idle)).exchange.car?.answers?.single())
        assertTrue(refused.permanent)
        assertIs<EcuAnswer.Damaged>(assertIs<ExchangeResult.Replied<*>>(session.live(wide)).exchange.car?.answers?.single())
        // The reply to another item means that requests and replies are out of step.
        adapter.replies["220102"] = SimulatedAdapter.Answer("7E80462010355")
        assertEquals(LinkLoss.Mismatch, reason(session.live(wide)))
    }

    @Test fun onlyAnObservedEcuOnTheExactBusCanBeAddressed() = runTest {
        val adapter = adapter(*replies)
        val session = session(adapter)
        for ((protocol, ecu) in listOf(Protocol.Can11Slow to "7E8", Protocol.Can11Fast to "7E9")) {
            val command = ObdCommands.manufacturer(protocol, ecu, RequestItem(0x21, 1), 2)
            assertSame(ExchangeResult.Unavailable, session.live(command))
        }
        assertTrue(adapter.received.isEmpty())
    }

    @Test fun aDifferentEcuCannotAnswerAnAddressedRequest() = runTest {
        val adapter = adapter("2101" to "7E9037F2178\r7E80461011234")
        val session = session(adapter)
        val start = currentTime
        assertEquals(listOf(0x12, 0x34), session.live(idle).data()[1])
        assertTrue(currentTime - start < 5000)
    }

    @Test fun anUnconfirmedResetCannotEnableBroadcasts() = runTest {
        val adapter = adapter(*replies, "ATSH7DF" to "?", "ATZ" to "?")
        val session = session(adapter)
        session.live(idle).data()
        assertEquals(LinkLoss.Unstable, reason(session.live(rpm)))
        assertEquals(LinkLoss.Unstable, reason(session.live(rpm)))
        assertEquals("ATZ", adapter.received.last())
    }
}

package com.avirup.elmobd.engine

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class AdapterCheckTest {
    private fun check(setup: SimulatedAdapter.() -> Unit = {}, then: TestScope.(CheckReport, SimulatedAdapter) -> Unit) = runTest {
        val adapter = SimulatedAdapter(backgroundScope).apply(setup)
        then(AdapterCheck({ adapter.transport() }, testTimeSource).run(), adapter)
    }
    private fun CheckReport.verdict(part: String) = findings.single { part in it.question }.verdict

    @Test fun goodAdapterAndCar() = check { report, adapter ->
        assertEquals("Finished", report.status)
        assertEquals(16, report.findings.size)
        for (f in report.findings) assertEquals(if ("STN" in f.question) Verdict.No else Verdict.Yes, f.verdict, "$f")
        assertEquals(2, adapter.connections)
        // Nothing that identifies the car is ever requested.
        assertTrue(adapter.received.none { it.startsWith("09") })
    }

    @Test fun ignitionOff() = check({ car = false }) { report, _ ->
        assertEquals("Finished", report.status)
        assertEquals(Verdict.NotTested, report.verdict("Finds a car"))
        assertEquals(Verdict.NotTested, report.verdict("faster with a hint"))
        assertEquals(Verdict.Yes, report.verdict("in step"))
    }

    @Test fun lateReplyFailsTheInterruptTest() = check({ lateReply = "7E8064100BE3EB813" }) { report, _ ->
        assertEquals("Finished", report.status)
        assertEquals(Verdict.No, report.verdict("in step"))
    }

    @Test fun adapterThatCannotBeInterrupted() = check({ ignoresInterrupt = true; replies["0100"] = SimulatedAdapter.Answer("NO DATA", kotlin.time.Duration.parse("10s")) }) { report, _ ->
        assertEquals(Verdict.No, report.verdict("in step"))
    }

    @Test fun oneSilentCommandDoesNotEndTheCheck() = check({ silent += "STI" }) { report, adapter ->
        assertEquals("Finished", report.status)
        assertEquals(Verdict.No, report.verdict("STN"))
        assertEquals(3, adapter.connections)
    }

    @Test fun settingsLostOnReconnect() = check({ losesSettings = true }) { report, _ ->
        assertEquals(Verdict.No, report.verdict("Keeps its settings"))
    }

    @Test fun secondStartUpTextDoesNotCostAConnection() =
        check({ replies["ATZ"] = SimulatedAdapter.Answer("ELM327 v1.5\r\r>\rELM327 v1.5") }) { report, adapter ->
            assertEquals("Finished", report.status)
            assertEquals(2, adapter.connections)
        }

    @Test fun noConnection() = check({ refusesConnections = 1 }) { report, _ ->
        assertTrue(report.status.startsWith("Stopped early"))
        assertTrue(report.findings.isEmpty())
    }

    @Test fun adapterWithoutIdentity() = check({ banner = "?" }) { report, _ ->
        assertEquals("Finished", report.status)
        assertEquals(Verdict.No, report.verdict("before a reset"))
        assertEquals(Verdict.No, report.verdict("same identity"))
        assertEquals(Verdict.NotTested, report.verdict("in step"))
    }

    @Test fun cancellingClosesTheConnection() = runTest {
        var closed = false
        val adapter = SimulatedAdapter(backgroundScope)
        val job = launch {
            AdapterCheck({ val t = adapter.transport(); object : Transport by t { override fun close() { closed = true; t.close() } } }, testTimeSource).run()
        }
        advanceTimeBy(1000)
        job.cancelAndJoin()
        assertTrue(closed)
    }
}

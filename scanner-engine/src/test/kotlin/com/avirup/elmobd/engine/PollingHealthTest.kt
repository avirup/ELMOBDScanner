package com.avirup.elmobd.engine

import kotlin.test.*

class PollingHealthTest {
    @Test fun countersDistinguishPartialRepliesAndClipCooldownAtExpiry() {
        val counter = PollingCounter()
        val first = counter.add(100, 100, PollResult(false, true, false, 1, 0))
        assertNull(first.successRate)
        assertNull(first.valuesPerSecond)
        counter.add(100, 300, PollResult(true, true, false, 2, 0))
        counter.add(300, 500, PollResult(true, false, false, 1, 0))
        counter.add(500, 700, PollResult(true, false, false, 0, 0))
        counter.add(700, 900, PollResult(false, true, true, 1, 30000))
        val total = counter.add(31000, 31100, PollResult(false, true, false, 1, 0))
        assertEquals(PollingHealth(31000, 3, 1, 6, 1, 30000), total)
        assertEquals(1.0 / 3, total.successRate)
        assertEquals(6.0 / 31, total.valuesPerSecond)
    }
}

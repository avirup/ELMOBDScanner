package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class GroupCompositionTest {
    private val car = VehicleScope()
    private val can = Protocol.Can11Fast
    private val available = CapabilityResolver().resolve(DiscoveryResult(car).with(can, 0,
        ObdDecoder.readings(can.decode(listOf("7E806410018180000")), mapOf(0 to 4)), 1, null))
    private val schedule = LiveSchedule()

    private fun want(vararg intervals: Pair<Int, Int>) {
        schedule.want(car, intervals.associate { (pid, ms) ->
            val interval = ms.milliseconds
            available.single { it.request.item == pid } to Urgency(1, interval, interval * 3)
        })
    }

    private fun group(at: Int) = assertIs<LiveSchedule.Plan>(schedule.next(at.milliseconds, true))
        .polls.map { it.request.item }.toSet()

    @Test fun closestIntervalsWinAmongEquallyUrgentCandidates() {
        want(12 to 400, 5 to 3000, 4 to 500, 13 to 400)
        assertEquals(setOf(12, 13, 4), group(0))
        assertEquals(setOf(5), group(0))
    }

    @Test fun aFastGroupDoesNotDoubleTheRateOfASlowReading() {
        want(12 to 400, 13 to 400, 5 to 3000)
        assertEquals(setOf(12, 13, 5), group(0))
        for (at in 400..2400 step 400) assertEquals(setOf(12, 13), group(at))
        assertEquals(setOf(12, 13, 5), group(2800))
    }

    @Test fun dueWorkWinsOverAnEarlyMatch() {
        want(12 to 400, 13 to 400, 4 to 500)
        group(0)
        want(12 to 400, 13 to 400, 4 to 500, 5 to 3000)
        assertEquals(setOf(5, 12, 13), group(400))
    }
}

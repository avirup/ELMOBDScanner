package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class PidCombinationTest {
    private val car = VehicleScope()
    private val can = Protocol.Can11Fast
    private fun decode(line: String, vararg widths: Pair<Int, Int>) =
        ObdDecoder.readings(can.decode(listOf(line)), mapOf(*widths))
    private val available = CapabilityResolver().resolve(DiscoveryResult(car).with(can, 0,
        decode("7E806410010180000", 0 to 4), 1, null))
    private val schedule = LiveSchedule()
    private var now = Duration.ZERO

    private fun want(vararg items: Int) {
        schedule.want(car, items.associate { item ->
            available.single { it.request.item == item } to Urgency(1, 1.seconds, 2.seconds)
        }, now)
        now += 1.seconds
    }

    private fun next() = assertIs<LiveSchedule.Plan>(schedule.next(now, true))
    private fun LiveSchedule.Plan.items() = polls.map { it.request.item }.toSet()

    @Test fun failureHistoryBelongsToThePairAcrossSuccessfulOtherGroups() {
        repeat(4) { index ->
            if (index % 2 == 0) want(12, 13) else want(13, 12)
            val pair = next()
            assertTrue(pair.group)
            schedule.take(pair, emptyList(), now, 0, null)
            repeat(2) {
                val retry = next()
                val answer = if (retry.polls.single().request.item == 12) decode("7E804410C1AF8", 12 to 2)
                    else decode("7E803410D32", 13 to 1)
                assertTrue(schedule.take(retry, answer, now, 0, null).retry)
            }
            want(12, 4)
            val other = next()
            assertEquals(setOf(4, 12), other.items())
            schedule.take(other, decode("7E8064104800C1AF8", 4 to 1, 12 to 2), now, 0, null)
        }
        want(12, 13)
        assertFalse(next().group)
        want(12, 13, 4)
        assertEquals(setOf(4, 12, 13), next().items())
        want(12, 13)
        now += 30.seconds
        assertTrue(next().group)
    }
}

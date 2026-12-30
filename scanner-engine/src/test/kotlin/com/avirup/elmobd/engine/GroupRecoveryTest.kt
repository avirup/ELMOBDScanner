package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.random.Random
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class GroupRecoveryTest {
    private val car = VehicleScope()
    private val protocol = Protocol.Can11Fast
    private fun decode(line: String, vararg widths: Pair<Int, Int>) =
        ObdDecoder.readings(protocol.decode(listOf(line)), mapOf(*widths))
    private val available = CapabilityResolver().resolve(DiscoveryResult(car).with(protocol, 0,
        decode("7E806410000180000", 0 to 4), 1, null))
    private val schedule = LiveSchedule().apply {
        want(car, available.associateWith { Urgency(1, 200.milliseconds, 1.seconds) })
    }
    private val rpm = decode("7E804410C1AF8", 12 to 2)
    private val speed = decode("7E803410D32", 13 to 1)
    private val both = decode("7E806410C1AF80D32", 12 to 2, 13 to 1)
    private var now = Duration.ZERO

    // Each exchange takes 200 ms. A healthy group delivers two values per exchange.
    private fun exchange(lose: Boolean = false, omitSpeed: Boolean = false, expectGroup: Boolean? = null): Int {
        val plan = assertIs<LiveSchedule.Plan>(schedule.next(now, can = true))
        if (expectGroup != null) assertEquals(expectGroup, plan.group, "At $now")
        val reply = when {
            lose -> emptyList()
            plan.group -> if (omitSpeed) rpm else both
            plan.polls.single().request.item == 12 -> rpm
            else -> speed
        }
        now += 200.milliseconds
        var delivered = 0
        schedule.take(plan, reply, now, 0, null, heard = { _, outcome, _ ->
            if (outcome == TripOutcome.Value) delivered++
        })
        return delivered
    }

    @Test fun successfulGroupsSeparateWholeGroupFailures() {
        repeat(5) {
            assertEquals(0, exchange(lose = true, expectGroup = true))
            assertEquals(1, exchange())
            assertEquals(1, exchange())
            assertEquals(2, exchange())
        }
    }

    @Test fun successfulSpeedRepliesSeparatePartialFailures() {
        repeat(5) {
            assertEquals(1, exchange(omitSpeed = true, expectGroup = true))
            assertEquals(1, exchange())
            assertEquals(2, exchange())
        }
    }

    // The first successful single confirms the failure. The other retry must not count again.
    private fun failGroup(): Duration {
        assertEquals(0, exchange(lose = true, expectGroup = true))
        assertEquals(1, exchange())
        val confirmed = now
        assertEquals(1, exchange())
        return confirmed
    }

    private fun singlesUntil(deadline: Duration) {
        while (now < deadline) assertEquals(1, exchange(expectGroup = false), "Expected a single at $now")
    }

    @Test fun fourFailuresPauseGroupsAndFailedProbesExtendThePause() {
        repeat(3) { failGroup() }
        for (delay in listOf(30, 60, 120, 240, 300, 300)) {
            singlesUntil(failGroup() + delay.seconds)
        }
        assertEquals(2, exchange())
        repeat(3) { failGroup() }
        singlesUntil(failGroup() + 30.seconds)
        assertEquals(2, exchange())
    }

    @Test fun anOmittedReadingCanRejoinAfterItsOwnCooldown() {
        repeat(3) {
            assertEquals(1, exchange(omitSpeed = true, expectGroup = true))
            assertEquals(1, exchange())
        }
        for (delay in listOf(30, 60)) {
            assertEquals(1, exchange(omitSpeed = true, expectGroup = true))
            assertEquals(1, exchange())
            singlesUntil(now + delay.seconds)
        }
        assertEquals(2, exchange())
    }

    @Test fun reconnectForgetsCooldown() {
        repeat(4) { failGroup() }
        assertEquals(1, exchange())
        schedule.forget()
        assertEquals(2, exchange())
    }

    @Test fun isolatedLossDoesNotSlowTheRestOfTheTrip() {
        val random = Random(143)
        repeat(9) {
            var delivered = 0
            repeat(3000) { delivered += exchange(lose = random.nextInt(1000) == 0) }
            assertTrue(delivered >= 5900, "Only $delivered of 6000 values in ten minutes ending at $now")
        }
    }
}

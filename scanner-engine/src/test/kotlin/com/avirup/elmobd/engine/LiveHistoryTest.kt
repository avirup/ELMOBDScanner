package com.avirup.elmobd.engine

import com.avirup.elmobd.core.VehicleScope
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class LiveHistoryTest {
    private val clock = TestTimeSource()
    private val history = LiveHistory(clock)
    private val car = VehicleScope().also(history::follow)

    private fun add(value: Double, vehicle: VehicleScope = car, key: ValueKey = rpm) =
        history.add(vehicle, key, value, history.now, 3.seconds)
    private fun values(key: ValueKey = rpm, last: Duration = LiveHistory.SPAN) = history.points(key, last).map { it.value }
    private fun joined() = history.points(rpm).map { it.joined }

    @Test fun equalValuesAndZeroArePoints() {
        for (value in listOf(800.0, 800.0, 0.0)) { add(value); clock += 1.seconds }
        assertEquals(listOf(800.0, 800.0, 0.0), values())
        assertEquals(listOf(false, true, true), joined())
        assertEquals(listOf(0.0), values(last = 1500.milliseconds))
        assertEquals(emptyList(), values(coolant))
    }

    @Test fun aGapStaysAGap() {
        add(1.0)
        clock += 2900.milliseconds
        add(2.0)
        clock += 3.seconds
        add(3.0)
        history.cut(car, coolant)
        add(4.0)
        history.cut(car, rpm)
        add(5.0)
        history.cut(car)
        add(6.0)
        assertEquals(listOf(false, true, false, true, false, false), joined())
    }

    @Test fun anotherCarStartsEmptyAndTheOldOneCannotReturn() {
        add(1.0)
        history.follow(car)
        assertEquals(listOf(1.0), values())
        val other = VehicleScope()
        history.follow(other)
        assertEquals(emptyList(), values())
        add(2.0)
        assertEquals(emptyList(), values())
        add(3.0, other)
        assertEquals(listOf(3.0), values())
        assertFalse(joined().single())
    }

    @Test fun theLengthIsLimited() {
        repeat(400) { add(it.toDouble()); clock += 1.seconds }
        // Aged since the last point as well.
        assertEquals(100.0, values().first())
        repeat(3000) { add(it.toDouble()); clock += 1.milliseconds }
        assertEquals(1200, values().size)
        assertEquals(2999.0, values().last())
        clock += 6.minutes
        assertEquals(emptyList(), values())
    }

    // Over the whole path, with a value nobody shows and a reconnect.
    @Test fun aReconnectKeepsTheLineWithAGapAndANewCarDoesNot() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(6.seconds)
        val before = scanner.history.points(rpm)
        assertTrue(before.size > 3, "${before.size}")
        assertTrue(before.drop(1).all { it.joined && it.value == 1726.0 })
        assertTrue(before.zipWithNext().all { (a, b) -> b.at > a.at })
        assertEquals(emptyList(), scanner.history.points(coolant))
        adapter.unplug()
        pass(8.seconds)
        val after = scanner.history.points(rpm)
        assertTrue(after.size > before.size)
        assertEquals(2, after.count { !it.joined })
        scanner.connect(transports)
        assertEquals(emptyList(), scanner.history.points(rpm))
    }
}

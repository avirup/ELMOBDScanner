package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.*
import com.avirup.elmobd.engine.Gear
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.vehicles.GaugeLimits
import java.util.Locale
import kotlin.test.*

class TileStateTest {
    private val rpm = MeasurementCatalogue.standard["engine.rpm"]
    private val status = MeasurementCatalogue.standard["fuel.status"]
    private val origin = Origin(Fact.Live(VehicleScope(), "7E8", "x"), Source.Connection, 1)

    private fun tile(measurement: Measurement, face: Face = Face.Dial) = Tile(measurement.id, face, 0, 0, 6, 6)
    private fun known(value: MeasuredValue) = Evidence.live(mapOf("x" to value), origin)
    private fun state(sample: Evidence<MeasuredValue>?, stale: Boolean = false, measurement: Measurement = rpm, pace: Pace = Pace.Normal) =
        tileState(tile(measurement), measurement, sample?.let { Seen(it, stale, pace) }, locale = Locale.ROOT)

    @Test fun aCurrentValueMovesTheNeedleAndZeroIsAValue() {
        val running = state(known(MeasuredValue.Number(1726.0)))
        assertEquals("1726", running.text)
        assertEquals(1726.0, running.value)
        assertEquals("Engine speed", running.title)
        val off = state(known(MeasuredValue.Number(0.0)))
        assertEquals("0", off.text)
        assertEquals(0.0, off.value)
        assertEquals("Engine speed, 0 rpm", off.spoken)
    }

    @Test fun anOldValueStaysWithoutANeedle() {
        val old = state(known(MeasuredValue.Number(1726.0)), stale = true)
        assertEquals("1726", old.text)
        assertTrue(old.old)
        assertNull(old.value)
        assertTrue(old.spoken.endsWith("old value"))
    }

    // Missing never looks like zero, and says why.
    @Test fun everythingElseIsADash() {
        val reasons = mapOf(Evidence.NotAsked to "Waiting", Evidence.NotAnswered() to "No answer", Evidence.Invalid to "Unreadable reply",
            known(MeasuredValue.NotAvailable) to "Not available")
        for ((sample, reason) in reasons) for (pace in listOf(Pace.Normal, Pace.Slow)) {
            val state = state(sample, pace = pace)
            assertEquals(DASH, state.text)
            assertEquals(reason, state.title)
            assertNull(state.value)
            assertFalse(state.old)
        }
        val absent = state(null)
        assertEquals(DASH, absent.text)
        assertEquals("Engine speed", absent.title)
        assertNull(absent.value)
        assertEquals("future.value".substringAfter('.'), tileState(Tile("future.value", Face.Dial, 0, 0, 3, 2), null, null).label)
    }

    // Unconfirmed values carry no mark, because the owner wants a clean dashboard.
    @Test fun statesAreWordsAndNeverGauges() {
        val state = state(known(status.value(listOf(2, 0))), measurement = status)
        assertEquals(Face.Number, state.face)
        assertNull(state.value)
        assertNull(state.unit)
        assertNotEquals(DASH, state.text)
        for (text in listOf("Off", "Closed loop, using oxygen sensor feedback", "one two three four five six seven eight nine ten eleven")) {
            val lines = lines(text)
            assertEquals(text, lines.joinToString(" "))
            assertTrue(lines.size <= 3)
        }
    }

    @Test fun aGearIsNeverGuessed() {
        val tile = Tile("transmission.gear", Face.Number, 0, 0, 5, 5)
        assertEquals("3", gearState(tile, Gear("3")).text)
        assertEquals(DASH to "Gear", gearState(tile, Gear()).let { it.text to it.title })
        assertEquals(DASH to "Learning gears", gearState(tile, Gear(learning = true)).let { it.text to it.title })
        assertEquals("3" to "Gear", gearState(tile, Gear("3", learning = true)).let { it.text to it.title })
    }

    @Test fun limitsOfTheCarSetTheScale() {
        val general = GaugeScale.of("engine.rpm", rpm, GaugeLimits())
        assertEquals(7000.0, general.high)
        assertNull(general.red)
        val eon = GaugeScale.of("engine.rpm", rpm, GaugeLimits(0.0, 7000.0, 6000.0))
        assertEquals(6 / 7f, assertNotNull(eon.red), 0.001f)
        assertEquals(8000.0, GaugeScale.of("engine.rpm", rpm, GaugeLimits(high = 8000.0)).high)
        // Only one end is known. The scale still has a length.
        for (limits in listOf(GaugeLimits(low = 9000.0), GaugeLimits(high = -5.0), GaugeLimits(redFrom = 9000.0)))
            assertTrue(GaugeScale.of("engine.rpm", rpm, limits).let { it.high > it.low && it.red == null })
    }

    @Test fun valuesOutsideStayAtTheEnd() {
        val scale = GaugeScale(-20.0, 100.0)
        assertEquals(0f, scale.position(-40.0))
        assertEquals(1f, scale.position(130.0))
        assertEquals(0.5f, scale.position(40.0))
    }

    @Test fun marksAreRound() {
        fun marks(low: Double, high: Double, thousands: Boolean = false) = GaugeScale(low, high, inThousands = thousands).let { scale ->
            val step = scale.step(9)
            scale.marks(step).map { scale.text(it, step) }
        }
        assertEquals((0..7).map { "$it" }, marks(0.0, 7000.0, thousands = true))
        assertEquals((0..9).map { "${it * 20}" }, marks(0.0, 180.0))
        assertEquals((8..16).map { "$it" }, marks(8.0, 16.0))
        assertEquals(listOf("-20", "0", "20", "40", "60", "80", "100"), marks(-20.0, 100.0))
        assertEquals(listOf("0.0", "0.2", "0.4", "0.6", "0.8", "1.0"), marks(0.0, 1.0))
        assertEquals(listOf("0", "20", "40", "60", "80", "100"), marks(0.0, 110.0))
    }

    @Test fun smallNoiseDoesNotFillATrend() {
        val scale = GaugeScale(0.0, 100.0)
        val range = lineRange(listOf(50.0, 50.4), scale)
        assertEquals(10.0, range.endInclusive - range.start, 1e-9)
        assertEquals(20.0..80.0, lineRange(listOf(20.0, 80.0, 30.0), scale))
        assertEquals(0.0..100.0, lineRange(emptyList(), scale))
    }
}

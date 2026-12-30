package com.avirup.elmobd.ui

import com.avirup.elmobd.core.*
import com.avirup.elmobd.engine.Pace
import java.util.Locale
import kotlin.test.*

class ReadingTextTest {
    private val rpm = Measurement("engine.rpm", "Speed", width = 16, unit = "rpm", divisor = 4.0)
    private val volts = Measurement("electrical.volts", "Volts", width = 16, unit = "V", divisor = 1000.0)
    private val trim = Measurement("fuel.trim", "Trim", width = 8, unit = "%", factor = 100.0, divisor = 128.0, offset = -100.0)
    private val gear = Measurement("test.gear", "Gear", width = 8, states = mapOf(1L to "First"))
    private val lamps = Measurement("test.lamps", "Lamps", width = 2, flags = listOf("Left", "Right"))
    private val origin = Origin(Fact.Live(VehicleScope(), "7E8", "x"), Source.Connection, 1)

    private fun known(value: MeasuredValue) = Evidence.live(mapOf("x" to value), origin)
    private fun shown(measurement: Measurement, value: MeasuredValue, stale: Boolean = false) =
        readingText(measurement, known(value), stale, Pace.Normal, Locale.ROOT)
    private fun number(measurement: Measurement, value: Double) = shown(measurement, MeasuredValue.Number(value)).text

    @Test fun decimalsFollowTheSensor() {
        assertEquals("1726", number(rpm, 1725.75))
        assertEquals("14.12", number(volts, 14.118))
        assertEquals("-2.3", number(trim, -2.34))
        assertEquals("0.0", number(trim, -0.01))
        assertEquals(ReadingText("0", "rpm"), shown(rpm, MeasuredValue.Number(0.0)))
    }

    @Test fun localizedDigitsKeepTheirValue() {
        val locale = Locale.forLanguageTag("ar-EG-u-nu-arab")
        val text = readingText(rpm, known(MeasuredValue.Number(1726.0)), false, Pace.Normal, locale)
        assertEquals("%.0f".format(locale, 1726.0), text.text)
    }

    @Test fun codesAndFlagsAreWords() {
        assertEquals("First", shown(gear, gear.value(listOf(1))).text)
        assertEquals("Code 9", shown(gear, gear.value(listOf(9))).text)
        assertEquals("Left", shown(lamps, lamps.value(listOf(0x80))).text)
        assertEquals("None", shown(lamps, lamps.value(listOf(0))).text)
    }

    // Missing, old and zero must never look the same.
    @Test fun nothingMissingLooksLikeAValue() {
        val missing = listOf(null, Evidence.NotAsked, Evidence.NotAnswered(), Evidence.Invalid, known(MeasuredValue.NotAvailable))
        for (sample in missing) for (pace in Pace.entries) {
            val text = readingText(rpm, sample, false, pace)
            assertFalse(text.isValue)
            assertNull(text.unit)
            assertTrue(text.text.none(Char::isDigit))
        }
        assertEquals("Waiting", readingText(rpm, null, false, Pace.Normal).text)
        assertEquals("Not available", readingText(rpm, null, false, Pace.Stopped).text)
        assertTrue(shown(rpm, MeasuredValue.Number(0.0), stale = true).old)
        assertNotNull(readingText(rpm, known(MeasuredValue.Number(1.0)), true, Pace.Slow).note)
    }

    @Test fun liveUnitsStayBesideLocalizedNumbers() {
        val speed = known(MeasuredValue.Number(2650.0))
        fun label(locale: Locale): String {
            val shown = readingText(rpm, speed, false, Pace.Normal, locale, grouped = true)
            return metricLabel(shown.text, shown.unit).text
        }
        assertEquals("2,650\u00a0rpm", label(Locale.US))
        assertEquals("2.650\u00a0rpm", label(Locale.GERMANY))
        assertEquals("Waiting", metricLabel("Waiting", null).text)
        assertEquals("2650", shown(rpm, MeasuredValue.Number(2650.0)).text)
    }
}

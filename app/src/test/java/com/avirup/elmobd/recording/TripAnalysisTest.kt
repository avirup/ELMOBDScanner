package com.avirup.elmobd.recording

import com.avirup.elmobd.engine.TripOutcome
import kotlin.test.*

class TripAnalysisTest {
    private fun sample(time: Long, value: Double?, gap: Boolean = false, link: Long = 1) =
        ReadingRow(time, link, 1, value, if (value == null) TripOutcome.NoAnswer else TripOutcome.Value, gap)

    @Test fun onlyKnownIntervalsContributeToDistance() {
        val meter = Distance()
        listOf(sample(0, 0.0), sample(5000, 72.0), sample(10001, 72.0), sample(10100, null),
            sample(11000, 36.0), sample(12000, 36.0, true), sample(13000, 36.0, link = 2),
            sample(14000, 36.0, link = 2)).forEach(meter::add)
        assertEquals(6000L, meter.covered)
        assertEquals(0.06, meter.km, 1e-8)
        assertEquals(36.0, meter.average, 1e-8)
    }

    @Test fun longPlotKeepsExtremesWithoutBridgingMissingValues() {
        val plot = Plot(0, 100000)
        for (i in 0L..100000L) plot.add(sample(i, when (i) {
            150L -> 44.0
            2000L -> null
            else -> 0.0
        }))
        val points = plot.points()
        assertTrue(points.size <= 1200)
        assertEquals(44.0, points.maxOf { it.value })
        assertNotEquals(points.first().segment, points.last().segment)
    }

    @Test fun csvEscapesLabelsAndDistinguishesZeroFromMissing() {
        val signal = Signal(1, "7E8", "test", "a,\"b\"", "km/h", true, true)
        assertTrue(csvRow(sample(1, 0.0), signal).contains("\"a,\"\"b\"\"\",0.0,"))
        assertTrue(csvRow(sample(2, null), signal).contains(",,\"km/h\",NoAnswer,"))
        assertTrue(csvRow(sample(3, null), signal.copy(name = "=1")).contains("\"'=1\""))
    }
}

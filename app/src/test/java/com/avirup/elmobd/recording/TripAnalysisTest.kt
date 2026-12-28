package com.avirup.elmobd.recording

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.engine.*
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
        val plot = Plot(0, 100000, 5000)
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

    @Test fun slowReadingsFormALineUntilTheyAreReallyMissing() {
        val longest = tripBreak("engine.coolant", true, emptyList()).inWholeMilliseconds
        val plot = Plot(0, 200000, longest)
        listOf(0L, 10000L, 20000L, 50000L, 120000L, 130000L).forEach { plot.add(sample(it, 80.0)) }
        assertEquals(listOf(1L, 1L, 1L, 1L, 2L, 2L), plot.points().map { it.segment })
    }

    @Test fun csvNamesCodesAndFlags() {
        fun signal(field: Measurement) = Signal(1, "7E8", field.id, field.name, "", false, true,
            labels = labels(definition(TripChannel("7E8", "6", "0101", field, true, null, null, "Connection"))))
        val light = signal(Measurement("test.light", "Light", width = 1, states = mapOf(0L to "Off", 1L to "On")))
        assertTrue(csvRow(sample(1, 1.0), light).contains(",1,\"On\",\"\",Value,"))
        assertTrue(csvRow(sample(1, 0.0), light).contains(",0,\"Off\","))
        // A code without an agreed meaning keeps its number, and a missing one gets no text.
        assertTrue(csvRow(sample(1, 7.0), light).contains(",7,\"\","))
        assertTrue(csvRow(sample(1, null), light).contains(",,,\"\",NoAnswer,"))
        val sensors = signal(Measurement("test.sensors", "Sensors", width = 3, flags = listOf("Third", "Second", "First")))
        assertTrue(csvRow(sample(1, 5.0), sensors).contains(",5,\"Third; First\","))
        assertTrue(csvRow(sample(1, 0.0), sensors).contains(",0,\"None\","))
    }

    @Test fun csvEscapesLabelsAndDistinguishesZeroFromMissing() {
        val signal = Signal(1, "7E8", "test", "a,\"b\"", "km/h", true, true)
        assertTrue(csvRow(sample(1, 0.0), signal).contains("\"a,\"\"b\"\"\",0.0,,\"km/h\",Value,"))
        assertTrue(csvRow(sample(2, null), signal).contains(",,,\"km/h\",NoAnswer,"))
        assertTrue(csvRow(sample(3, null), signal.copy(name = "=1")).contains("\"'=1\""))
    }
}

package com.avirup.elmobd.ui

import com.avirup.elmobd.dashboard.GaugeScale
import com.avirup.elmobd.engine.HistoryPoint
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class GraphTest {
    @Test fun theScaleIsRoundAndHoldsEveryPoint() {
        val general = GaugeScale(0.0, 7000.0)
        for (values in listOf(listOf(812.0, 3427.0), listOf(800.0), emptyList(), listOf(0.0, 6900.0), listOf(290.0, 1210.0))) {
            val (scale, step) = graphScale(values, general)
            assertTrue(values.all { it in scale.low..scale.high }, "$values")
            assertTrue(scale.high - scale.low >= 700)
            // The lowest and highest line lie on the ends.
            val marks = scale.marks(step)
            assertEquals(scale.low, marks.first(), 1e-6)
            assertEquals(scale.high, marks.last(), 1e-6)
            assertTrue(marks.size in 2..7, "$marks")
        }
    }

    @Test fun thePaceIgnoresPauses() {
        fun point(at: Int, joined: Boolean = true) = HistoryPoint(at.milliseconds, 1.0, joined)
        val points = listOf(point(0, false), point(400), point(800), point(9000, false), point(9400), point(9900))
        assertEquals(400.milliseconds, reached(points))
        assertNull(reached(points.take(3)))
        assertNull(reached(emptyList()))
        // Only the latest, after the pace has changed.
        val slower = points + (1..21).map { point(10_000 + it * 2000) }
        assertEquals(2.seconds, reached(slower))
    }

    @Test fun averageUsesElapsedTimeAndSkipsBrokenSegments() {
        val points = listOf(
            HistoryPoint(0.seconds, 0.0, false),
            HistoryPoint(1.seconds, 20.0, true),
            HistoryPoint(4.seconds, 20.0, true),
            HistoryPoint(50.seconds, 90.0, false)
        )
        assertEquals(17.5, coveredAverage(points))
        assertNull(coveredAverage(points.take(1)))
        assertNull(coveredAverage(points.takeLast(2)))
        assertNull(coveredAverage(emptyList()))
    }

    @Test fun chartDescriptionSkipsTheInitialBreakAndCountsActualGaps() {
        val a = HistoryPoint(1.seconds, 0.0, false)
        val b = HistoryPoint(2.seconds, 1.0, true)
        val c = HistoryPoint(30.seconds, 2.0, false)
        assertEquals("Trend, no readings yet", trendDescription(emptyList(), 1))
        assertFalse(trendDescription(listOf(a, b), 1).contains("gap"))
        assertTrue(trendDescription(listOf(a, b, c), 5).endsWith("1 gap"))
    }

    @Test fun trendShowsAllThreeStatisticsWithoutInventingSamples() {
        val empty = trendStatistics(emptyList())
        assertEquals(listOf("Minimum", "Average", "Maximum"), empty.map { it.first })
        assertTrue(empty.all { it.second == null })
        val a = HistoryPoint(5.seconds, 0.0, false)
        val b = HistoryPoint(55.seconds, 37.0, false)
        assertEquals(listOf(0.0, null, 37.0), trendStatistics(listOf(a, b)).map { it.second })
    }
}

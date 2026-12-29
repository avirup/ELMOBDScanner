package com.avirup.elmobd.ui

import com.avirup.elmobd.recording.PlotPoint
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.*

class TripPresentationTest {
    @Test fun endUsesDriveDurationBeforeRoundingToMinutes() {
        val start = Instant.parse("2026-12-29T16:25:55Z").toEpochMilli()
        assertEquals("16:25 - 17:49", tripStamp(start, 5_034_000, ZoneOffset.UTC).range)
        assertEquals("16:25 - 16:26", tripStamp(start, 5_000, ZoneOffset.UTC).range)
    }

    @Test fun midnightIsRelativeToThePhoneTimeZone() {
        val start = Instant.parse("2026-12-31T18:25:00Z").toEpochMilli()
        val stamp = tripStamp(start, 600_000, ZoneOffset.ofHoursMinutes(5, 30))
        assertEquals("23:55 - 00:05 (+1 day)", stamp.range)
    }

    @Test fun inspectionSnapsToARealPointAcrossAGap() {
        val points = listOf(PlotPoint(0, 0.0, 1), PlotPoint(9000, 50.0, 2))
        assertEquals(points.last(), tripSample(points, 5000))
        assertNull(tripSample(emptyList(), 5000))
    }
}

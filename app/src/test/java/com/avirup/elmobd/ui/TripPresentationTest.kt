package com.avirup.elmobd.ui

import com.avirup.elmobd.recording.PlotPoint
import com.avirup.elmobd.diagnostics.dayAndTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.*

class TripPresentationTest {
    private fun formats(hours24: Boolean) = PhoneFormats(hours24, Locale.ENGLISH) { plainPatterns.getValue(it) }

    @Test fun endUsesDriveDurationBeforeRoundingToMinutes() {
        val start = Instant.parse("2026-12-29T16:25:55Z").toEpochMilli()
        assertEquals("16:25 - 17:49", tripStamp(start, 5_034_000, ZoneOffset.UTC, formats(true)).range)
        assertEquals("16:25 - 16:26", tripStamp(start, 5_000, ZoneOffset.UTC, formats(true)).range)
    }

    @Test fun midnightIsRelativeToThePhoneTimeZone() {
        val start = Instant.parse("2026-12-31T18:25:00Z").toEpochMilli()
        val stamp = tripStamp(start, 600_000, ZoneOffset.ofHoursMinutes(5, 30), formats(true))
        assertEquals("23:55 - 00:05 (+1 day)", stamp.range)
        assertEquals("2026-12-31 23:55:00", stamp.searchDate)
    }

    @Test fun timesFollowTheTwelveHourSwitch() {
        val start = Instant.parse("2026-12-31T18:25:00Z").toEpochMilli()
        val stamp = tripStamp(start, 600_000, ZoneOffset.ofHoursMinutes(5, 30), formats(false))
        assertEquals("11:55 PM - 12:05 AM (+1 day)", stamp.range)
        assertEquals("Today, 6:25 PM", dayAndTime(start, start, ZoneOffset.UTC, formats(false)))
        assertEquals("Today, 18:25", dayAndTime(start, start, ZoneOffset.UTC, formats(true)))
    }

    @Test fun theClockFollowsTheSwitchAndHasNoPm() {
        val at = Instant.parse("2026-12-31T18:05:00Z").toEpochMilli()
        assertEquals("6:05", formats(false).clock(at, ZoneOffset.UTC))
        assertEquals("18:05", formats(true).clock(at, ZoneOffset.UTC))
        // The same object must still write "PM" elsewhere.
        val both = formats(false)
        both.clock(at, ZoneOffset.UTC)
        assertEquals("6:05 PM", both.time(at, ZoneOffset.UTC))
        assertEquals("h:mm", withoutHalf("a h:mm"))
        assertEquals("h:mm", withoutHalf("h:mm\u202Fa"))
        assertEquals("h 'bar' mm", withoutHalf("h 'bar' mm a"))
    }

    @Test fun timesCanBeTypedIntoTheSearch() {
        val narrow = PhoneFormats(false, Locale.ENGLISH) { "h:mm\u202Fa" }
        assertEquals("6:25 PM", narrow.time(Instant.parse("2026-12-31T18:25:00Z").toEpochMilli(), ZoneOffset.UTC))
    }

    @Test fun datesFollowTheOrderAndLanguageOfThePhone() {
        val american = PhoneFormats(false, Locale.US) { mapOf("yMMMd" to "MMM d, yyyy", "MMMd" to "MMM d").getValue(it) }
        val french = PhoneFormats(true, Locale.FRENCH) { mapOf("yMMMM" to "MMMM yyyy").getValue(it) }
        val date = LocalDate.of(2026, 12, 29)
        assertEquals("Dec 29, 2026", american.date(date))
        assertEquals("Dec 29", american.date(date, year = false))
        assertEquals("décembre 2026", french.month(Instant.parse("2026-12-29T12:00:00Z").toEpochMilli(), ZoneOffset.UTC))
    }

    @Test fun countsAndReadingsUseTheSameLocaleAndHideNegativeZero() {
        assertEquals("1.234.567", whole(1234567L, Locale.GERMANY))
        assertEquals("1.234,50", 1234.5.fixed(2, Locale.GERMANY, grouped = true))
        assertEquals("1234.50", 1234.5.fixed(2, Locale.US))
        assertEquals("0,00", (-0.001).fixed(2, Locale.GERMANY))
        assertEquals("-0.01", (-0.01).fixed(2, Locale.US))
    }

    @Test fun comparisonSpeechIncludesBothTripsAndMissingValues() {
        assertEquals("Distance. Trip A, 0 km. Trip B, unavailable.", spokenComparison("Distance", "0 km", "—"))
    }

    @Test fun inspectionSnapsToARealPointAcrossAGap() {
        val points = listOf(PlotPoint(0, 0.0, 1), PlotPoint(9000, 50.0, 2))
        assertEquals(1, tripSampleIndex(points, 5000))
        assertEquals(0, tripSampleIndex(points, 4000))
        assertNull(tripSampleIndex(emptyList(), 5000))
    }
}

package com.avirup.elmobd.ui

import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.recording.Journey
import kotlin.test.*

class TripBrowserTest {
    private val first = Journey(1, "1", "a", "Daily", 0, 1000, 1000, TripEnd.Stopped, 2, 0, null, "Detour")
    private val second = first.copy(id = "2", car = "b", note = "")
    private val third = second.copy(id = "3", car = null, name = "")
    private val trips = listOf(first, second, third)
    private val stamps = trips.associate {
        val month = if (it == third) "Jan" else "Feb"
        it.id to TripStamp(month, "3 $month", "3 $month 2026", "10:00 - 10:05", "2026-02-03 10:00:03")
    }
    private fun matches(term: String = "", car: String? = null, exclude: String? = null) =
        tripMonths(trips, stamps, term, car, exclude)

    @Test fun backFromResultsKeepsTheFirstTripAndReturnsThroughThePicker() {
        val review = TripRoute.Review(first.id)
        val picker = TripRoute.Candidates(first.id)
        val results = TripRoute.Results(first.id, second.id)
        assertEquals<TripRoute?>(picker, results.parent())
        assertEquals<TripRoute?>(review, picker.parent())
        assertEquals<TripRoute?>(TripRoute.Trips, review.parent())
        assertNull(TripRoute.Trips.parent())
        assertEquals<TripRoute>(results, results.restored(trips))
        assertEquals<TripRoute>(picker, results.restored(trips - second))
        assertEquals<TripRoute>(TripRoute.Trips, results.restored(trips - first))
        assertEquals<TripRoute>(picker, TripRoute.Results(first.id, first.id).restored(trips))
    }

    @Test fun noteIsSearchableWithoutChangingTheCardLabel() {
        val trip = matches("  detOUR ").values.flatten().single()
        assertEquals(first, trip)
        assertEquals("Daily", trip.carLabel)
        assertTrue(matches(first.reason.label).isEmpty())
    }

    @Test fun filterUsesIdentityEvenWhenNamesMatch() {
        assertEquals(listOf(second), matches("daily", "b").values.flatten())
        assertTrue(matches("detour", "b").isEmpty())
        assertEquals(listOf(third), matches("unassigned", "").values.flatten())
    }

    @Test fun comparisonExcludesOnlyTheSelectedTripAndKeepsMonthOrder() {
        val candidates = matches(exclude = first.id)
        assertEquals(listOf("Feb", "Jan"), candidates.keys.toList())
        assertEquals(listOf(second, third), candidates.values.flatten())
        assertTrue(matches("detour", exclude = first.id).isEmpty())
    }

    @Test fun matchingUsesBothDisplayedDatesAndTimeRanges() {
        assertEquals(listOf(first, second), matches("3 Feb 2026").values.flatten())
        assertEquals(listOf(third), matches("3 Jan 10:00").values.flatten())
        assertEquals(trips, matches("2026-02-03 10:00:03").values.flatten())
        assertEquals(trips, matches("10:05").values.flatten())
    }
}

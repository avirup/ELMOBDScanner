package com.avirup.elmobd.ui

import com.avirup.elmobd.recording.TripFuel
import com.avirup.elmobd.vehicles.FuelModel
import kotlin.test.*

class TripReviewTest {
    private val recorded = FuelModel(1000, 80.0, 14.7, 750.0, 1.0)
    private val current = recorded.copy(correction = 1.1)

    @Test fun recalculationIsOptionalAndOlderTripsCanUseCurrentSettings() {
        assertEquals(recorded, reviewModel(recorded, current, false))
        assertEquals(current, reviewModel(recorded, current, true))
        assertEquals(current, reviewModel(null, current, false))
        assertEquals(recorded, reviewModel(recorded, null, true))
        assertNull(reviewModel(null, null, false))
    }

    @Test fun fuelCsvNeedsSettingsAndEstimateCoverageEvenWhenEcuRateExists() {
        val standard = listOf(TripExport.Readings, TripExport.Archive)
        val totals = TripFuel(emptyList(), null, recorded)
        assertEquals(standard, tripExports(recorded, null))
        totals.reported.add(1000, 1.0, null)
        assertEquals(standard, tripExports(recorded, totals))
        totals.estimated.add(1000, 0.0, null)
        assertEquals(standard, tripExports(null, totals))
        assertEquals(standard + TripExport.Fuel, tripExports(recorded, totals))
    }
}

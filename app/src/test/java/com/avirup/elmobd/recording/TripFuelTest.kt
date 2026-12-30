package com.avirup.elmobd.recording

import com.avirup.elmobd.engine.TripOutcome
import com.avirup.elmobd.vehicles.FuelModel
import kotlin.test.*

class TripFuelTest {
    private fun signal(channel: Long, field: String, unit: String) =
        Signal(channel, "A", field, field, unit, true, true)

    private val rate = signal(1, "fuel.rate", "L/h")
    private val speed = signal(2, "vehicle.speed", "km/h")
    private fun TripFuel.sample(time: Long, channel: Long, value: Double?, gap: Boolean = false, link: Long = 1) =
        add(ReadingRow(time, link, channel, value, if (value == null) TripOutcome.NoAnswer else TripOutcome.Value, gap))

    @Test fun fuelAndMatchedSpeedHaveDifferentCoverage() {
        val fuel = TripFuel(listOf(rate, speed), "A", null)
        fuel.sample(0, 2, 36.0)
        fuel.sample(0, 1, 3.6)
        fuel.sample(1000, 1, 3.6)
        fuel.sample(4000, 1, 3.6)
        assertEquals(0.004, fuel.reported.litres, 1e-9)
        assertEquals(1000L, fuel.reported.paired)
        assertEquals(10.0, assertNotNull(fuel.reported.economy), 1e-9)
    }

    @Test fun zeroIsValidAndInterruptionsBreakIntegration() {
        val fuel = TripFuel(listOf(rate), null, null)
        fuel.sample(0, 1, 0.0)
        fuel.sample(1000, 1, 0.0)
        fuel.sample(2000, 1, null)
        fuel.sample(3000, 1, 3.6)
        fuel.sample(4000, 1, 3.6, gap = true)
        fuel.sample(5000, 1, 3.6, link = 2)
        fuel.sample(12000, 1, 3.6, link = 2)
        assertEquals(1000L, fuel.reported.covered)
        assertEquals(0.0, fuel.reported.litres)
        assertNull(fuel.reported.economy)
    }

    @Test fun estimateNeedsFreshInputsFromTheSameEcu() {
        val signals = listOf(signal(1, "engine.rpm", "rpm"), signal(2, "intake.map", "kPa"),
            signal(3, "intake.temperature", "°C"))
        val model = FuelModel(1000, 80.0, 14.7, 750.0, 1.0)
        val fuel = TripFuel(signals, "A", model)
        fuel.sample(0, 2, 80.0)
        fuel.sample(0, 3, 30.0)
        fuel.sample(0, 1, 2000.0)
        fuel.sample(2000, 1, 2000.0)
        fuel.sample(4000, 1, 2000.0)
        assertEquals(2000L, fuel.estimated.covered)
        assertEquals(0L, fuel.reported.covered)
        assertTrue(TripFuel(signals, "B", model).channels.isEmpty())
    }

    @Test fun calibrationNeedsCompleteMatchingTrips() {
        val trip = Journey(1, "one", "car", "Example", 0, 10000, 10000,
            com.avirup.elmobd.engine.TripEnd.Stopped, 100, 0, "A", "")
        val row = CalibrationTrip(trip, 100.0, 10.0, 9500)
        val fill = com.avirup.elmobd.vehicles.Fill("2026-01-01", 200, 12.0, null, true)
        val tank = com.avirup.elmobd.vehicles.Tank(fill, 100, 12.0, null)
        assertEquals(1.2, tank.correctionFor(listOf(row)))
        assertNull(tank.calibrationIssue(listOf(row.copy(km = 95.0))))
        assertNull(tank.calibrationIssue(listOf(row.copy(km = 105.0))))
        assertEquals(CalibrationIssue.NoSelection, tank.calibrationIssue(emptyList()))
        assertEquals(CalibrationIssue.Coverage, row.copy(paired = 9499).issue)
        assertEquals(CalibrationIssue.Incomplete, row.copy(trip = trip.copy(gaps = 1)).issue)
        assertEquals(CalibrationIssue.Distance, tank.calibrationIssue(listOf(row.copy(km = 94.9))))
        assertEquals(CalibrationIssue.NoFuel, tank.calibrationIssue(listOf(row.copy(litres = 0.0))))
        assertEquals(CalibrationIssue.Range, tank.calibrationIssue(listOf(row.copy(litres = 1.0))))
        assertNull(tank.correctionFor(listOf(row.copy(paired = 9499))))
        assertNull(tank.correctionFor(listOf(row.copy(km = 106.0))))
        assertNull(tank.correctionFor(listOf(row.copy(trip = trip.copy(gaps = 1)))))
        assertNull(tank.correctionFor(listOf(row.copy(litres = 0.0))))
    }

    @Test fun exportSeparatesZeroFromUnavailable() {
        val readings = mutableListOf<Double?>()
        val fuel = TripFuel(listOf(rate), "A", null) { _, source, value, _ ->
            assertEquals("ecu", source)
            readings.add(value)
        }
        fuel.sample(0, 1, 0.0)
        fuel.sample(1000, 1, null)
        assertEquals(listOf(0.0, null), readings)
    }
}

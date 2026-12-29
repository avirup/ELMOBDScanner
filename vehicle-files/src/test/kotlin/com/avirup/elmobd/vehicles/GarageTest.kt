package com.avirup.elmobd.vehicles

import kotlin.test.*

class GarageTest {
    private val first = Fill("2026-01-01", 100, 12.0, 100.0, true)
    private val partial = Fill("2026-01-02", 200, 8.0, null, false)
    private val last = Fill("2026-01-03", 400, 12.0, 120.0, true)

    @Test fun onlyCompleteTanksCount() {
        assertTrue(Garage(fills = listOf(first, partial)).tanks().isEmpty())
        val garage = Garage(fills = listOf(last, partial, first, partial.copy(km = 500)))
        val tank = garage.tanks().single()
        assertEquals(15.0, tank.kmPerLitre)
        assertNull(tank.cost)
        assertEquals(500, garage.currentKm)
        assertEquals(120.0, Garage(fills = listOf(first, last)).tanks().single().cost)
    }

    @Test fun detailsBelongToOneCarAndOlderRecordsStartEmpty() {
        val garage = Garage("Mine", 300, FuelModel(1000, 80.0, 14.7, 750.0, 1.0),
            listOf(first), listOf(Service(first.date, "Oil", 500, 1500, 0.0)))
        val stored = RecordJson.car(RecordJson.text(CarRecord("one", garage = garage)))
        assertEquals(garage, stored.garage)
        assertEquals(500, stored.garage.currentKm)
        assertEquals(Garage(), RecordJson.car("""{"format":3,"id":"two"}""").garage)
    }

    @Test fun fourStrokeEstimateUsesCorrectionOnce() {
        val model = FuelModel(1000, 100.0, 15.0, 800.0, 1.0)
        // 30 cubic metres per hour at one kg per cubic metre.
        assertEquals(2.5, model.litresPerHour(1000.0, 86.115, 26.85), 1e-8)
        assertEquals(3.0, model.copy(correction = 1.2).litresPerHour(1000.0, 86.115, 26.85), 1e-8)
        assertFailsWith<IllegalArgumentException> { model.copy(gramsPerLitre = 0.0) }
    }

    @Test fun remindersUseTheFirstLimitAndLatestService() {
        val today = java.time.LocalDate.of(2026, 5, 1)
        val service = Service("2026-01-01", "Oil", 1000, 6000, null, "2026-05-01", "Filter")
        assertTrue(service.due(2000, today))
        assertTrue(service.due(6000, today.minusDays(1)))
        assertFalse(service.due(5999, today.minusDays(1)))
        val replacement = service.copy(work = "oil", km = 5000, nextDate = null, nextKm = null)
        assertTrue(Garage(services = listOf(replacement, service)).reminders().isEmpty())
        val fill = first.copy(fuel = "Petrol", station = "Station", notes = "Test", cost = 120.0)
        val garage = Garage(services = listOf(service), fills = listOf(fill))
        assertEquals(garage, RecordJson.car(RecordJson.text(CarRecord("one", garage = garage))).garage)
        assertEquals(10.0, fill.pricePerLitre)
        assertNull(partial.pricePerLitre)
    }

    @Test fun formatFourKeepsExistingLogs() {
        val old = RecordJson.car("""{"format":4,"id":"one","garage":{"fills":[
            {"date":"2026-01-01","km":100,"litres":12.0,"cost":100.0,"full":true}]}}""")
        assertEquals(first, old.garage.fills.single())
    }
}

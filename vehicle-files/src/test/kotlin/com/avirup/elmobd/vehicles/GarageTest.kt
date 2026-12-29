package com.avirup.elmobd.vehicles

import java.time.LocalDate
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
            listOf(first), listOf(Service(first.date, km = 500, nextKm = 1500, cost = 0.0, items = listOf(ServiceItem.EngineOil, ServiceItem.Coolant))), "2026-01-04")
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

    private val today = LocalDate.of(2026, 5, 1)
    private val oil = Service("2026-01-01", km = 1000, nextKm = 6000, cost = null, nextDate = "2026-07-01", items = listOf(ServiceItem.EngineOil))
    private fun next(km: Int, day: LocalDate = today, visit: Service = oil) = assertNotNull(Garage(odometer = km, services = listOf(visit)).nextService(day))

    @Test fun theLimitThatIsFurtherUsedDecides() {
        val near = next(5918)
        assertEquals(82, near.kmLeft)
        assertEquals(61, near.daysLeft)
        assertTrue(near.distanceDecides && near.soon && !near.due)
        assertEquals(0.98f, near.used, 0.01f)
        val early = next(1500)
        assertFalse(early.distanceDecides || early.soon || early.due)
        assertTrue(next(6000).due)
        assertFalse(next(5999).due)
        assertTrue(next(1500, LocalDate.of(2026, 7, 1)).due)
        // Past both limits, the bar stays full.
        assertEquals(1f, next(9000, LocalDate.of(2027, 1, 1)).used)
        assertEquals(-3000, next(9000).kmLeft)
        assertTrue(next(1500, visit = oil.copy(nextDate = null)).distanceDecides)
        assertFalse(next(1500, visit = oil.copy(nextKm = null)).distanceDecides)
    }

    @Test fun aCarHasOneReminder() {
        val later = oil.copy(date = "2026-04-01", km = 5000, nextKm = 10_000, nextDate = null)
        val quiet = later.copy(date = "2026-04-20", km = 5400, nextKm = null)
        assertNull(Garage(services = listOf(quiet)).nextService(today))
        // A visit without a reminder keeps the one that runs.
        val kept = Garage().with(null, oil).with(null, quiet)
        assertEquals(oil, kept.reminder)
        // A later one replaces it, whatever was done. An older one entered afterwards does not.
        val replaced = kept.with(null, later)
        assertEquals(later, replaced.reminder)
        assertEquals(1, replaced.services.count { it.reminds })
        assertEquals(later, replaced.with(null, oil.copy(date = "2025-01-01")).reminder)
        // Switching it off or removing the visit does not bring back an old one.
        assertNull(replaced.with(later, later.copy(nextKm = null)).reminder)
        assertNull(replaced.with(later, null).reminder)
        assertEquals(2, replaced.with(later, null).services.size)
    }

    @Test fun theOdometerNamesItsDate() {
        assertNull(Garage().reading)
        assertEquals(Odometer(300, null), Garage(odometer = 300).reading)
        assertEquals(Odometer(300, "2026-02-01"), Garage(odometer = 300, odometerDate = "2026-02-01", fills = listOf(first)).reading)
        assertEquals(Odometer(400, last.date), Garage(odometer = 400, fills = listOf(first, last)).reading)
    }

    @Test fun sparkPlugsAreNotForDiesel() {
        assertEquals(listOf(ServiceItem.SparkPlugs), ServiceItem.entries.filter { !it.fits(Energy.Diesel) })
        assertTrue(ServiceItem.entries.all { it.fits(Energy.Petrol) && it.fits(null) })
    }

    @Test fun everyFieldOfALogReturns() {
        val fill = first.copy(fuel = "Petrol", station = "Station", notes = "Test", cost = 120.0)
        val garage = Garage(services = listOf(oil.copy(notes = "Bulb")), fills = listOf(fill))
        assertEquals(garage, RecordJson.car(RecordJson.text(CarRecord("one", garage = garage))).garage)
        assertEquals(10.0, fill.pricePerLitre)
        assertNull(partial.pricePerLitre)
    }

    // The old free text moves to the notes, and the reminder of the latest visit stays.
    @Test fun formatSixServicesAreKept() {
        val garage = RecordJson.car("""{"format":6,"id":"one","garage":{"odometer":900,"services":[
            {"date":"2026-04-01","work":"Oil","km":800,"nextKm":5800,"cost":10.0,"nextDate":"2026-10-01","notes":"Filter"},
            {"date":"2026-01-01","work":"Brake fluid","km":500,"nextKm":null,"cost":null,"nextDate":"2028-01-01"}]}}""").garage
        assertEquals(listOf("Oil. Filter", "Brake fluid"), garage.services.map { it.notes })
        assertTrue(garage.services.all { it.work.isEmpty() && it.items.isEmpty() })
        assertEquals(listOf(5800, null), garage.services.map { it.nextKm })
        assertEquals(listOf("2026-10-01", null), garage.services.map { it.nextDate })
        assertEquals(10.0, garage.services.first().cost)
        assertEquals(garage, RecordJson.car(RecordJson.text(CarRecord("one", garage = garage))).garage)
    }

    @Test fun formatFourKeepsExistingLogs() {
        val old = RecordJson.car("""{"format":4,"id":"one","garage":{"fills":[
            {"date":"2026-01-01","km":100,"litres":12.0,"cost":100.0,"full":true}]}}""")
        assertEquals(first, old.garage.fills.single())
    }
}

package com.avirup.elmobd.ui

import com.avirup.elmobd.vehicles.Energy
import com.avirup.elmobd.vehicles.Fill
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.Service
import com.avirup.elmobd.vehicles.ServiceItem
import com.avirup.elmobd.vehicles.nextService
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.*

class GarageFormsTest {
    private val before = Locale.getDefault()
    @BeforeTest fun english() = Locale.setDefault(Locale.UK)
    @AfterTest fun restore() = Locale.setDefault(before)

    private val today = LocalDate.of(2026, 12, 29)
    private val fill = Fill("2026-12-24", 49_018, 22.15, 2315.0, true)
    private val fuelled = Garage(fills = listOf(fill))
    private val typed = FillInput("2026-12-29", "49416", "21,40", "2236.30", true, "Petrol", "", " ")
    private fun check(input: FillInput, old: Fill? = null) = FillCheck(fuelled, old, input, today)

    @Test fun collapsedDetailsShowSavedFieldsWithoutRepeatingNoteText() {
        assertEquals("Petrol", typed.detailsSummary())
        assertEquals("Petrol · Station · Note added", typed.copy(station = " Station ", notes = "Receipt").detailsSummary())
        assertEquals("Optional details", typed.copy(fuel = "").detailsSummary())
    }

    @Test fun aFillUpPreviewsPriceAndKeepsEconomyInTheFuelLog() {
        val good = check(typed)
        assertEquals(398, good.saved?.tanks()?.single()?.distance)
        assertEquals("18.6", economy(assertNotNull(good.saved).tanks().single().kmPerLitre))
        assertEquals(104.5, assertNotNull(good.pricePerLitre), 0.001)
        assertEquals(2, good.saved?.fills?.size)
        assertEquals("", good.fill?.notes)
        assertTrue(assertNotNull(check(typed.copy(full = false)).saved).tanks().isEmpty())
        assertNull(check(typed.copy(cost = "")).fill?.cost)
        assertNull(check(typed.copy(cost = "0")).pricePerLitre)
    }

    @Test fun aMistakeInAFillUpIsNamedAtItsField() {
        assertEquals("Used on 24 Dec", check(typed.copy(km = "49018")).kmError)
        assertNull(check(typed.copy(km = "49018")).saved)
        assertNull(check(typed.copy(km = "49018"), old = fill).kmError)
        assertEquals(1, check(typed.copy(km = "49020"), old = fill).saved?.fills?.size)
        assertNotNull(check(typed.copy(km = "4.5")).kmError)
        assertNotNull(check(typed.copy(litres = "0")).litresError)
        assertNotNull(check(typed.copy(cost = "-1")).costError)
        assertNull(check(typed.copy(date = "2026-12-30")).fill)
        // Nothing typed yet is not a mistake.
        val empty = check(typed.copy(km = "", litres = "", cost = ""))
        assertTrue(listOf(empty.kmError, empty.litresError, empty.costError, empty.fill).all { it == null })
    }

    @Test fun fillDatesFollowDistanceButAllowSameDayAndBackdatedEntries() {
        val earlier = typed.copy(date = "2026-12-23")
        assertNull(check(earlier).saved)
        assertNull(check(typed.copy(km = "49000")).saved)
        assertNotNull(check(earlier.copy(km = "49000")).saved)
        assertNotNull(check(typed.copy(date = fill.date)).saved)
        assertNotNull(check(earlier, old = fill).saved)
    }

    private val july = Service("2026-07-14", km = 44_100, nextKm = 49_100, cost = 3850.0, nextDate = "2027-01-14", items = listOf(ServiceItem.EngineOil))
    private val serviced = Garage(services = listOf(july))
    private val visit = ServiceInput("2026-12-29", "49018", setOf(ServiceItem.WheelAlignment, ServiceItem.EngineOil), "", "", true, Interval.usual)
    private fun check(input: ServiceInput, old: Service? = null) = ServiceCheck(serviced, old, input, today)

    @Test fun taskPickerKeepsOldSelectionsEditableAfterChangingVehicleFile() {
        assertFalse(ServiceItem.SparkPlugs in visit.taskOptions(Energy.Diesel))
        val saved = visit.copy(items = visit.items + ServiceItem.SparkPlugs)
        assertTrue(ServiceItem.SparkPlugs in saved.taskOptions(Energy.Diesel))
        assertTrue(ServiceItem.SparkPlugs in visit.taskOptions(null))
    }

    @Test fun aServiceNeedsWorkOrANote() {
        val good = check(visit)
        assertEquals("Next at 54,018 km or 29 Jun 2027", good.reminder)
        assertEquals(listOf(ServiceItem.EngineOil, ServiceItem.WheelAlignment), good.service?.items)
        assertEquals("Engine oil and filter, wheel alignment", good.service?.summary)
        assertEquals(good.service, good.saved?.reminder)
        assertNull(check(visit.copy(items = emptySet(), notes = " ")).service)
        assertEquals("Bulb", check(visit.copy(items = emptySet(), notes = " Bulb ")).service?.notes)
        assertNull(check(visit.copy(date = "2026-12-30")).service)
        assertNotNull(check(visit.copy(km = "x")).kmError)
        assertNotNull(check(visit.copy(cost = "x")).costError)
    }

    @Test fun theReminderSwitchSaysWhatItDoes() {
        assertEquals("Keeps the one at 49,100 km or 14 Jan 2027", check(visit.copy(remind = false)).reminder)
        assertEquals(july, check(visit.copy(remind = false)).saved?.reminder)
        assertEquals("No reminder", check(visit.copy(remind = false), old = july).reminder)
        assertEquals("A later visit already sets it, at 49,100 km or 14 Jan 2027", check(visit.copy(date = "2026-01-16", km = "39260")).reminder)
        assertEquals(july, check(visit.copy(date = "2026-01-16", km = "39260")).saved?.reminder)
        val none = check(visit.copy(interval = Interval(null, null)))
        assertNotNull(none.reminderError)
        assertNull(none.service)
        assertEquals("Next at 54,018 km", check(visit.copy(interval = Interval(5000, null))).reminder)
        assertEquals("Next at 29 Jun 2027", check(visit.copy(interval = Interval(null, 6))).reminder)
        // A huge odometer cannot overflow.
        assertNull(check(visit.copy(km = "2147483647", interval = Interval(5000, null))).service)
    }

    @Test fun fuelValidationUsesInclusiveBoundsAndNamesTheInvalidField() {
        assertNotNull(FuelCheck("1", "1", "1", "100", "0.1").model)
        assertNotNull(FuelCheck("100000", "300", "100", "2000", "10").model)
        for (cc in listOf("", "0", "100001", "1.5")) {
            val check = FuelCheck(cc, "80", "14.7", "740", "1")
            assertNotNull(check.engineError)
            assertNull(check.advancedError)
            assertNull(check.model)
        }
        for (check in listOf(
            FuelCheck("1000", "0.9", "14", "740", "1"),
            FuelCheck("1000", "301", "14", "740", "1"),
            FuelCheck("1000", "80", "0", "740", "1"),
            FuelCheck("1000", "80", "101", "740", "1"),
            FuelCheck("1000", "80", "14", "99", "1"),
            FuelCheck("1000", "80", "14", "2001", "1"),
            FuelCheck("1000", "80", "14", "740", "0.09"),
            FuelCheck("1000", "80", "14", "740", "10.1"),
            FuelCheck("1000", "80", "14", "740", "")
        )) {
            assertNull(check.model)
            assertTrue(check.summary.contains(assertNotNull(check.advancedError)))
        }
    }

    @Test fun litresKeepThePrecisionOfEachScreen() {
        assertEquals("0.00 L", litresText(0.0))
        Locale.setDefault(Locale.GERMANY)
        assertEquals("12,34 L", litresText(12.344))
        assertEquals("12,344 L", litresText(12.344, 3))
    }

    @Test fun longCorrectionsStayEditableAndOnlySummariesRound() {
        Locale.setDefault(Locale.GERMANY)
        val exact = 10.0 / 9
        val text = exact.typed()
        assertTrue(text.length > 11)
        assertTrue(acceptsEdit(text, text.dropLast(1), 10))
        assertFalse(acceptsEdit(text, text + "1", 10))
        val check = FuelCheck("1000", "80", "14,7", "740", text)
        assertEquals(exact, assertNotNull(check.model).correction)
        assertTrue(check.summary.endsWith("×1,1111"))
        assertEquals(1.25, FuelCheck("1000", "80", "14,7", "740", "1,25").model?.correction)
    }

    @Test fun calibrationIncludesBothLocalDatesAcrossMidnight() {
        val zone = ZoneOffset.ofHoursMinutes(5, 30)
        val window = tankWindow(today.minusDays(1), today, zone)
        val start = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertFalse(start - 1 in window)
        assertTrue(start in window)
        assertTrue(end - 1 in window)
        assertFalse(end in window)
    }

    @Test fun tankWindowFollowsClockChanges() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        for ((date, hours) in listOf("2025-03-30" to 23, "2025-10-26" to 25)) {
            val day = LocalDate.parse(date)
            val range = tankWindow(day, day, zone)
            assertEquals(hours * 3600000L, range.last - range.first + 1)
        }
    }

    @Test fun replacingAReminderKeepsTheEarlierVisit() {
        val newer = check(visit)
        assertTrue(newer.replacesReminder)
        val saved = assertNotNull(newer.saved)
        assertEquals(2, saved.services.size)
        assertEquals(july.items, saved.services.first().items)
        assertFalse(saved.services.first().reminds)
        assertFalse(check(visit.copy(remind = false)).replacesReminder)
        assertFalse(check(visit.copy(date = "2026-01-16", km = "39260")).replacesReminder)
        assertFalse(check(visit, old = july).replacesReminder)
    }

    @Test fun anIntervalReturnsAsItWasChosen() {
        assertEquals(Interval(5000, 6), Interval.of(july))
        val odd = july.copy(nextKm = null, nextDate = "2027-01-20")
        assertEquals(Interval(null, null, "2027-01-20"), Interval.of(odd))
        assertEquals("2027-01-20", Interval.of(odd).date(july.date))
        // The end of a shorter month still counts as whole months.
        assertEquals(Interval(null, 6), Interval.of(Service("2026-08-31", km = 1, nextKm = null, cost = null, nextDate = "2027-02-28")))
    }

    @Test fun editCarReturnsToThePageThatOpenedIt() {
        assertEquals(GarageView.Details, GarageView.Edit.parent(GarageView.Details))
        assertEquals(GarageView.Overview, GarageView.Edit.parent(GarageView.Overview))
        assertEquals(GarageView.Overview, GarageView.Details.parent(GarageView.Edit))
    }

    @Test fun theOdometerNeverFallsBelowTheLog() {
        fun check(km: String, garage: Garage = fuelled) = OdometerCheck(garage, " AB ", km, today)
        assertEquals("A fill-up or service already has 49,018 km", check("49000").error)
        assertNull(check("49000").saved)
        val same = assertNotNull(check("49018").saved)
        assertEquals("AB", same.registration)
        assertNull(same.odometer)
        val higher = assertNotNull(check("49500").saved)
        assertEquals("49,500 km on 29 Dec", higher.reading?.text(today))
        // A wrong entry can be lowered again, or removed.
        assertEquals(49_200, check("49200", higher).saved?.currentKm)
        assertEquals(49_018, check("", higher).saved?.currentKm)
        // Saving only the registration does not renew the date.
        assertEquals("2026-01-01", check("49500", higher.copy(odometerDate = "2026-01-01")).saved?.odometerDate)
    }

    @Test fun whatIsLeftReadsNaturally() {
        fun left(km: Int, day: LocalDate = today) = assertNotNull(serviced.copy(odometer = km).nextService(day)).left.let { "${it.first} ${it.second}" }
        assertEquals("82 km left", left(49_018))
        assertEquals("316 km overdue", left(49_416))
        assertEquals("Due now", left(49_100))
        assertEquals("1 day left", left(44_200, LocalDate.of(2027, 1, 13)))
        assertEquals("Due today", left(44_200, LocalDate.of(2027, 1, 14)))
        assertEquals("6 days overdue", left(44_200, LocalDate.of(2027, 1, 20)))
    }

    @Test fun moneyFollowsTheCountry() {
        val rupees = Money("in", Locale.US)
        assertEquals("₹", rupees.sign)
        assertEquals("₹3,850", rupees.total(3850.0))
        assertEquals("₹2,236.30", rupees.total(2236.3))
        assertEquals("₹104.50", rupees.rate(104.5))
        assertEquals("€5.70", Money("IE", Locale.UK).rate(5.7))
        for (unknown in listOf(null, "", "xx", "abc")) assertEquals("5.70", Money(unknown, Locale.UK).rate(5.7))
    }

    @Test fun numbersUseThePhonesDecimalMarkAndReadBackTheSame() {
        for ((locale, text) in listOf(Locale.UK to "21.45", Locale.GERMANY to "21,45")) {
            Locale.setDefault(locale)
            assertEquals(text, 21.45.typed())
            assertEquals(21.45, 21.45.typed().number())
            assertEquals("0", 0.0.typed())
            assertEquals("49000", 49_000.0.typed())
            assertEquals(-20.5, (-20.5).typed().number())
        }
        assertEquals(21.45, "٢١٫٤٥".number())
    }

    @Test fun separatorsFollowTheRegion() {
        Locale.setDefault(Locale("en", "IN"))
        for ((text, value) in listOf("1,200" to 1200.0, "1,200.50" to 1200.5, "1,20,000" to 120_000.0, "-1,200" to -1200.0,
            "21,4" to 21.4, "21,40" to 21.4, "0,500" to 0.5, "1200.5" to 1200.5, "1,200.505" to 1200.505, ".5" to 0.5))
            assertEquals(value, text.number(), text)
        for (text in listOf("1.200,50", "1,2,3", "1,200,", "1.2.3", "a", "")) assertNull(text.number(), text)
        assertEquals(49_018, "49,018".distance())
        for (text in listOf("49.018", "21,4", "-5")) assertNull(text.distance(), text)

        Locale.setDefault(Locale.GERMANY)
        for ((text, value) in listOf("1.200" to 1200.0, "1.200,50" to 1200.5, "1,200" to 1.2, "21.4" to 21.4, "21,4" to 21.4))
            assertEquals(value, text.number(), text)
        assertNull("1,200.50".number())
        assertEquals(49_018, "49.018".distance())
    }

    @Test fun datesDropTheYearOnlyWhenItIsThisOne() {
        assertEquals("24 Dec", shortDate("2026-12-24", today))
        assertEquals("14 Jan 2027", shortDate("2027-01-14", today))
        assertEquals("14 Jan 2027", dateText("2027-01-14"))
        assertEquals("Today", recentDate("2026-12-29", today))
        assertEquals("28 Dec", recentDate("2026-12-28", today))
    }

    @Test fun lastSeenHasATimeOnlyToday() {
        fun at(date: LocalDate, hour: Int) = date.atTime(hour, 23).toInstant(ZoneOffset.UTC).toEpochMilli()
        fun seen(date: LocalDate) = seen(at(date, 16), at(today, 18), ZoneOffset.UTC)
        assertEquals("Not seen yet", seen(null))
        assertTrue(seen(today).startsWith("Last seen today, "))
        assertEquals("Last seen 14 Dec", seen(LocalDate.of(2026, 12, 14)))
        assertEquals("Last seen 14 Dec 2025", seen(LocalDate.of(2025, 12, 14)))
    }

    @Test fun vehicleContactAndOdometerDatesStayIndependent() {
        assertEquals("Last seen just now", CarStatus.Connected.lastContact(null))
        assertEquals("Not seen yet", CarStatus.Away.lastContact(null))
        assertEquals("Not seen yet", CarStatus.Recognising.lastContact(null))
        assertEquals("No reading yet", Garage().reading.updateLabel())
        assertEquals("Update date unknown", Garage(odometer = 0).reading.updateLabel())
        assertEquals("Last updated 24 Dec 2026", fuelled.reading.updateLabel())
        val manual = fuelled.copy(odometer = fill.km + 1, odometerDate = "2026-12-29")
        assertEquals("Last updated 29 Dec 2026", manual.reading.updateLabel())
        assertEquals("49,019 km", kmText(manual.currentKm!!))
    }

    @Test fun theCardSaysWhatEconomyStillNeeds() {
        val partial = fill.copy(km = 48_000, full = false)
        assertEquals("2 full tanks", Garage(odometer = 49_000).economyNeeds())
        assertEquals("2 full tanks", Garage(fills = listOf(partial)).economyNeeds())
        assertEquals("1 more full tank", Garage(fills = listOf(partial, fill)).economyNeeds())
        assertNull(Garage(fills = listOf(partial, fill)).tanks().averageEconomy())
        val done = Garage(fills = listOf(fill, fill.copy(km = 49_416, litres = 21.4)))
        assertEquals("18.6", economy(assertNotNull(done.tanks().averageEconomy())))
    }

    @Test fun historiesStartWithTheNewest() {
        val garage = Garage(fills = listOf(fill.copy(km = 1), fill, fill.copy(km = 5)), services = listOf(july.copy(date = "2025-01-01"), july))
        assertEquals(listOf(1, 2, 0), garage.fillsByDate())
        assertEquals(fill, garage.latestFill)
        assertNull(Garage().latestFill)
        assertEquals(listOf(1, 0), garage.servicesByDate())
    }
}

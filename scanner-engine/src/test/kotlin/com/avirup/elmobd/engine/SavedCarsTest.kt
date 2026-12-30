package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.GaugeLimits
import com.avirup.elmobd.vehicles.Tuning
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.VehicleFileReader
import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

// What returns after the app was closed. Every Bench is one run of the app.
class SavedCarsTest {
    private val folder = Files.createTempDirectory("cars").toFile()
    @AfterTest fun clean() { folder.deleteRecursively() }

    private val model = file()
    private val here = "AA:BB"
    private val one = replies + identity(CAR_ONE)
    private val plain = replies + identity(null)
    private fun identity(vin: String?, calibration: String = "EXAMPLE-001") =
        mapOf("0904" to calibrationReply("7E8", calibration)) + if (vin != null) mapOf("0902" to vinReply("7E8", vin)) else emptyMap()

    private fun TestScope.app(vararg files: VehicleFile, run: Bench.() -> Unit) {
        val bench = Bench(this, files.toList(), CarStore(folder))
        bench.pass(1.milliseconds)
        bench.run()
        bench.scanner.disconnect()
        bench.pass(3.seconds)
    }
    private fun Bench.start(replies: Map<String, String>, address: String? = here) {
        car(adapter, replies)
        scanner.connect(transports, address, "OBDII")
        pass(8.seconds)
    }
    private fun Bench.rename(id: String, name: String) {
        val car = checkNotNull(scanner.cars.value?.get(id))
        assertTrue(scanner.editCar(car, car.garage, name, null))
    }

    private val Bench.selected get() = scanner.selectedFile.value
    private val Bench.record get() = scanner.currentCar.value?.let { scanner.cars.value?.get(it) }

    @Test fun aSavedCarSparesItsPages() = runTest {
        app { start(one); assertEquals(1, asked("0120")) }
        app {
            want(fuel)
            start(one)
            assertEquals(CarIdentity.Known(CAR_ONE), scanner.identity.value)
            assertEquals(0, asked("0120"))
            assertEquals(Source.LocalCopy, source(fuel))
            assertNotNull(number(fuel))
            // The VIN follows the first page, and the calibration is still checked.
            assertEquals(listOf("0902", "0904"), adapter.received.filter { it.startsWith("09") })
        }
    }

    @Test fun anotherCarGetsNothing() = runTest {
        app(model) { start(one); scanner.choose(null) }
        app(model) {
            start(replies + identity(CAR_TWO))
            assertEquals(1, asked("0120"))
            assertEquals(SelectedFile(model, byApp = true, noticeDue = true), selected)
            assertEquals(2, scanner.cars.value?.size)
        }
        app(model) { start(one); assertNull(selected) }
    }

    @Test fun choicesAndNameReturn() = runTest {
        val own = file(id = "own.choice", calibration = "OTHER")
        val two = mapOf("0100" to "7E906410000100000\r7E806410000100000") + identity(CAR_ONE)
        app(model, own) {
            start(two)
            scanner.choose(own)
            scanner.chooseMainEcu("7E9")
            rename(assertNotNull(scanner.currentCar.value), " Mine ")
        }
        app(model, own) {
            start(two)
            assertEquals(SelectedFile(own, byApp = false, noticeDue = false), selected)
            assertEquals(MainEcu.Found("7E9", byDriver = true), scanner.mainEcu.value)
            assertEquals("Mine", record?.name)
        }
        // The file is gone, so the driver's decision about it no longer counts. It returns with the file.
        app(model) { start(two); assertEquals(SelectedFile(model, byApp = true, noticeDue = true), selected) }
        app(model, own) { start(two); assertEquals(own, selected?.file) }
    }

    @Test fun aFileCanBeChosenForASavedCarWithoutAConnection() = runTest {
        val own = file(id = "own.choice", calibration = "OTHER")
        app(model, own) { start(one); assertEquals(model, selected?.file) }
        app(model, own) {
            val id = assertNotNull(scanner.cars.value).keys.single()
            val car = checkNotNull(scanner.cars.value?.get(id))
            assertTrue(scanner.editCar(car, car.garage, "", ScannerRepository.FileEdit(own)))
            assertNull(selected)
            assertEquals(CarRecord.FileDecision(own.id), scanner.cars.value?.get(id)?.file)
            start(one)
            assertEquals(SelectedFile(own, byApp = false, noticeDue = false), selected)
            // The car is connected now, so the choice counts at once.
            val connected = assertNotNull(record)
            assertTrue(scanner.editCar(connected, connected.garage, "", ScannerRepository.FileEdit(null)))
            assertNull(selected)
            // Another car on the road is not touched.
            assertFalse(scanner.editCar(car.copy(id = "unknown"), car.garage, "", ScannerRepository.FileEdit(own)))
            assertNull(selected)
        }
    }

    @Test fun theNoticeComesOnceForEachCarAndFile() = runTest {
        app(model) { start(one); scanner.noticeShown(assertNotNull(selected)) }
        app(model) {
            start(one)
            assertEquals(SelectedFile(model, byApp = true, noticeDue = false), selected)
            start(replies + identity(CAR_ONE, "NEW-SOFTWARE"))
            assertNull(selected)
        }
        app(model) { start(one); assertEquals(true, selected?.noticeDue) }
    }

    @Test fun anEarlyDecisionDoesNotBringTheNoticeBack() = runTest {
        val two = mapOf("0100" to "7E906410000100000\r7E806410000100000") + identity(CAR_ONE)
        app(model) { start(two); scanner.noticeShown(assertNotNull(selected)) }
        app(model) {
            car(adapter, two)
            adapter.replies["0904"] = SimulatedAdapter.Answer(calibrationReply("7E8", "EXAMPLE-001"), 3.seconds)
            scanner.connect(transports, here)
            while (record == null) pass(10.milliseconds)
            scanner.chooseMainEcu("7E9")
        }
        app(model) {
            start(two)
            assertEquals(MainEcu.Found("7E9", byDriver = true), scanner.mainEcu.value)
            assertEquals(SelectedFile(model, byApp = true, noticeDue = false), selected)
        }
    }

    private fun serial(value: String) = "22F18C" to frames("7E8", listOf(0x62, 0xF1, 0x8C) + value.map { it.code })

    @Test fun duplicateSerialNeverSelectsTheFirstRecord() {
        val serial = com.avirup.elmobd.vehicles.EngineSerial("EXAMPLE-928", "7E8", 5, null)
        val all = listOf(CarRecord("one", CAR_ONE, engineSerial = serial), CarRecord("two", CAR_TWO, engineSerial = serial))
        assertNull(all.bySerial(serial))
    }

    @Test fun eitherIdentifierRestoresTheSameGarageAcrossAdapters() = runTest {
        val key = serial("EXAMPLE-923")
        app { start(one + key); rename(assertNotNull(record).id, "Mine") }
        app {
            start(plain + key, "CC:DD")
            val first = assertNotNull(record)
            assertEquals(CarIdentity.BySerial, scanner.identity.value)
            assertEquals("Mine", first.name)
            assertEquals(CAR_ONE, first.vin)
            assertNull(scanner.discovered.value.identity.freshVin("7E8"))
            start(one)
            assertEquals(first.id, record?.id)
            assertEquals("EXAMPLE-923", record?.engineSerial?.value)
            assertEquals(1, scanner.cars.value?.size)
        }
    }

    @Test fun serialAloneRequiresOneConfirmationAndCanGainAVin() = runTest {
        val key = serial("EXAMPLE-924")
        app { start(plain + key); assertNull(record); assertTrue(scanner.confirmCar()) }
        app {
            start(plain + key, "CC:DD")
            val first = assertNotNull(record)
            assertEquals(CarIdentity.BySerial, scanner.identity.value)
            start(one + key)
            assertEquals(first.id, record?.id)
            assertEquals(CAR_ONE, record?.vin)
        }
    }

    @Test fun calibrationEchoDoesNotReplaceASavedSerial() = runTest {
        app {
            start(one + serial("EXAMPLE-937"))
            start(one + serial("EXAMPLE-001"))
            assertEquals("EXAMPLE-937", record?.engineSerial?.value)
        }
    }

    @Test fun replacementRetiresOnlyThePreviousSerial() = runTest {
        val old = serial("EXAMPLE-925")
        app {
            start(one + old)
            val id = assertNotNull(record).id
            start(one + serial("EXAMPLE-926"))
            assertEquals(id, record?.id)
            start(plain + old)
            assertNull(record)
            start(plain + serial("EXAMPLE-926"))
            assertEquals(id, record?.id)
        }
    }

    @Test fun conflictingKeysCannotJoinTwoCars() = runTest {
        val key = serial("EXAMPLE-927")
        app {
            start(one + key)
            val first = assertNotNull(record).id
            val other = replies + identity(CAR_TWO)
            start(other)
            val second = assertNotNull(record).id
            start(other + key)
            assertEquals(second, record?.id)
            assertNull(scanner.cars.value?.get(first)?.engineSerial)
            start(plain + key)
            assertEquals(second, record?.id)
            assertEquals(2, scanner.cars.value?.size)
        }
    }

    @Test fun confirmedCarGainsItsVinWithoutLosingHistory() = runTest {
        app(model) {
            start(plain)
            assertTrue(scanner.confirmCar())
            scanner.choose(model)
            rename(assertNotNull(record).id, "Mine")
        }
        app(model) {
            start(plain - "0904")
            val id = assertNotNull(record).id
            assertEquals(SelectedFile(model, byApp = false, noticeDue = false), selected)
            start(one)
            assertEquals(id, record?.id)
            assertEquals(CAR_ONE, record?.vin)
            assertEquals("Mine", record?.name)
            assertEquals(1, scanner.cars.value?.size)
            assertEquals(SelectedFile(model, byApp = false, noticeDue = false), selected)
        }
    }

    // A second car that gives a VIN must not take over the first one's record.
    @Test fun aCarWithAVinDoesNotTakeOverAConfirmedOne() = runTest {
        app {
            start(plain)
            assertTrue(scanner.confirmCar())
            pass(1.seconds)
            val first = scanner.currentCar.value
            start(replies + identity(CAR_TWO, "EXAMPLE-002"))
            assertNotEquals(first, scanner.currentCar.value)
            assertEquals(CAR_TWO, record?.vin)
            start(plain)
            // Two cars now share the adapter. Neither can be chosen by adapter alone.
            assertNull(record)
            assertTrue(scanner.confirmCar(first))
            assertEquals(first, scanner.currentCar.value)
            assertNull(record?.vin)
        }
    }

    @Test fun vinLinksTheAdapterAndRemembersTheAutomaticNotice() = runTest {
        app(model) {
            start(one)
            scanner.noticeShown(assertNotNull(selected))
        }
        app(model) {
            start(plain)
            assertEquals(CAR_ONE, record?.vin)
            assertEquals(false, selected?.noticeDue)
            start(plain, "CC:DD")
            assertNull(record)
        }
    }

    @Test fun retryUsesTheCandidateWithoutActivatingIt() = runTest {
        val marked = VehicleFileReader().read("""
            {"format":5,"id":"example.retry","version":1,"name":"Example","source":"Test","licence":"None",
             "identity":{"vin":"0902"},"protocol":"6","ecus":[{"address":"7E8","name":"Engine","calibrations":["EXAMPLE-001"]}]}
        """)
        app(marked) {
            start(plain)
            assertEquals(2, asked("0902"))
            assertEquals(0, asked("22F190"))
            assertEquals(marked, selected?.file)
        }
    }

    @Test fun lateVinRestoresTheNoticeOrNoFileBeforeSelection() = runTest {
        app(model) {
            start(one)
            scanner.noticeShown(assertNotNull(selected))
        }
        repeat(2) { attempt ->
            app(model) {
                car(adapter, plain)
                val late = frames("7E8", listOf(0x62, 0xF1, 0x90) + CAR_ONE.map { it.code })
                adapter.replies["22F190"] = SimulatedAdapter.Answer(late, 2.seconds)
                scanner.connect(transports, here)
                repeat(300) { if (asked("22F190") == 0) pass(10.milliseconds) }
                assertEquals(1, asked("22F190"))
                assertNull(selected)
                pass(6.seconds)
                assertEquals(CAR_ONE, record?.vin)
                if (attempt == 0) {
                    assertEquals(false, selected?.noticeDue)
                    scanner.choose(null)
                } else assertNull(selected)
            }
        }
    }

    @Test fun confirmingBeforeDisconnectKeepsAnEarlierDecision() = runTest {
        app(model) {
            start(plain)
            scanner.choose(null)
            assertTrue(scanner.confirmCar())
        }
        app(model) {
            start(plain)
            pass(1.seconds)
            assertNotNull(record)
            assertNull(selected)
        }
    }

    @Test fun aVinCannotBeConfirmedAway() = runTest {
        app {
            assertFalse(scanner.confirmCar())
            start(one)
            val first = assertNotNull(scanner.currentCar.value)
            start(replies + identity(CAR_TWO))
            assertFalse(scanner.confirmCar(first))
            assertFalse(scanner.confirmCar("unknown"))
            // Not even when the car it does belong to was forgotten.
            scanner.forgetCar(assertNotNull(scanner.currentCar.value))
            assertFalse(scanner.confirmCar(first))
            // The only remaining car was already linked by VIN.
            start(plain)
            assertEquals(first, scanner.currentCar.value)
            assertEquals(CAR_ONE, record?.vin)
            start(plain)
            assertEquals(first, scanner.currentCar.value)
        }
    }

    @Test fun aForgottenCarStaysForgottenWhileConnected() = runTest {
        app(model) {
            start(one)
            scanner.forgetCar(assertNotNull(scanner.currentCar.value))
            pass(1.seconds)
            scanner.choose(null)
            replug(one)
            assertNull(record)
            assertEquals(emptyMap(), scanner.cars.value)
        }
        app(model) {
            assertEquals(emptyMap(), scanner.cars.value)
            start(one)
            assertEquals(model, selected?.file)
            assertNotNull(record)
        }
    }

    @Test fun theAdaptersLastProtocolIsTriedFirst() = runTest {
        app { start(one); assertEquals(0, asked("ATTPA6")) }
        app { start(one); assertEquals(1, asked("ATTPA6")) }
        app { start(one, "CC:DD"); assertEquals(0, asked("ATTPA6")) }
    }

    @Test fun aDecisionJustBeforeTheAppEndsIsKept() = runTest {
        app(model) { start(one); scanner.choose(null) }
        app(model) { start(one); assertNull(selected) }
    }

    @Test fun aFailedWriteDoesNotBlockForgettingAnotherCar() = runTest {
        val store = CarStore(folder)
        store.save(CarRecord("one"))
        store.save(CarRecord("two"))
        app {
            rename("one", "A".repeat(300_000))
            scanner.forgetCar("two")
            pass(1.seconds)
            assertEquals(StorageProblem.NotSaved, scanner.storageProblem.value)
            assertEquals(listOf(CarRecord("one")), store.load().cars)
            rename("one", "Mine")
            pass(1.seconds)
            assertNull(scanner.storageProblem.value)
            assertEquals("Mine", store.load().cars.single().name)
        }
    }

    @Test fun storageTroubleNeverStopsReading() = runTest {
        app { start(one) }
        folder.listFiles()!!.single { it.name.startsWith("car-") }.writeText("{")
        app {
            assertEquals(StorageProblem.Damaged, scanner.storageProblem.value)
            want(rpm)
            start(one)
            assertEquals(1726.0, number(rpm))
            assertEquals(1, scanner.cars.value?.size)
        }
        folder.deleteRecursively()
        folder.writeText("in the way")
        app {
            want(rpm)
            start(one)
            assertEquals(StorageProblem.NotSaved, scanner.storageProblem.value)
            assertEquals(1726.0, number(rpm))
            rename(assertNotNull(scanner.currentCar.value), "Mine")
            pass(1.seconds)
            assertEquals(StorageProblem.NotSaved, scanner.storageProblem.value)
            assertTrue(folder.delete())
            scanner.retryStorage()
            pass(1.seconds)
            assertNull(scanner.storageProblem.value)
        }
        app { assertEquals("Mine", scanner.cars.value?.values?.single()?.name) }
    }

    @Test fun offlineCarEditIsOneChangeAndRejectsAnOutdatedSnapshot() = runTest {
        val before = CarRecord("one", noticeShownFor = model.id)
        CarStore(folder).save(before)
        val garage = before.garage.copy(odometer = 200)
        app {
            assertTrue(scanner.editCar(before, garage, " Mine ", ScannerRepository.FileEdit(null)))
            assertFalse(scanner.editCar(before, before.garage, "Old", null))
            pass(1.seconds)
        }
        app {
            assertEquals(before.copy(garage = garage, name = "Mine", file = CarRecord.FileDecision(null)),
                scanner.cars.value?.get("one"))
        }
    }

    @Test fun nothingReturnsForATripWithoutTheIdentityCheck() = runTest {
        app(model) { start(one); scanner.choose(null) }
        app(model) {
            car(adapter, one)
            adapter.replies["0902"] = SimulatedAdapter.Answer(vinReply("7E8", CAR_ONE), 3.seconds)
            scanner.connect(transports, here)
            pass(2.seconds)
            assertNull(record)
            assertNull(selected)
            pass(8.seconds)
            assertNotNull(record)
            assertNull(selected)
            assertEquals(0, asked("0120"))
        }
    }

    private val fast = one + ("010C" to "7E804410C8000")

    // Limits belong to this car. The next one starts with its own.
    @Test fun limitsAreSavedWithTheCar() = runTest {
        val own = GaugeLimits(0.0, 6500.0, 5500.0)
        app {
            assertFalse(scanner.setLimits("engine.rpm", own))
            start(one)
            assertFalse(scanner.setLimits("engine.rpm", GaugeLimits(high = 1.0, redFrom = 2.0)))
            assertTrue(scanner.setLimits("engine.rpm", own))
            assertTrue(scanner.setLimits("engine.coolant", own))
            assertTrue(scanner.setLimits("engine.coolant", null))
        }
        app {
            assertEquals(Tuning(), scanner.tuning.value)
            start(replies + identity(CAR_TWO))
            assertEquals(Tuning(), scanner.tuning.value)
        }
        app {
            start(one)
            assertEquals(mapOf("engine.rpm" to own), scanner.tuning.value.limits)
            scanner.forgetCar(assertNotNull(scanner.currentCar.value))
            assertEquals(Tuning(), scanner.tuning.value)
        }
    }

    @Test fun revScaleFollowsTheRedZoneUnlessTheTopIsExplicit() {
        val id = "engine.rpm"
        val red = GaugeLimits(redFrom = 6000.0)
        fun top(limits: GaugeLimits) = gaugeLimits(id, Tuning(mapOf(id to limits), 9000.0), null).high
        assertEquals(7000.0, top(red))
        assertEquals(8500.0, top(red.copy(redFrom = 7500.0)))
        assertEquals(8000.0, top(red.copy(high = 8000.0)))
        // A vehicle file needs only the red line.
        val file = VehicleFileReader().read("""{"format": 4, "id": "example.red", "version": 1, "name": "Example", "source": "Test",
            "licence": "None", "gauges": {"engine.rpm": {"redFrom": 5800}}}""")
        assertEquals(GaugeLimits(null, 6800.0, 5800.0), gaugeLimits(id, Tuning(rpmTop = 9000.0), file))
    }

    @Test fun aGeneralScaleGrowsOnce() = runTest {
        app {
            want(rpm)
            start(fast)
            assertEquals(8192.0, number(rpm))
            assertEquals(9000.0, scanner.tuning.value.rpmTop)
        }
        app {
            want(rpm)
            start(one)
            assertEquals(GaugeLimits(high = 9000.0), gaugeLimits("engine.rpm", scanner.tuning.value, null))
            // A known scale stays as it is.
            scanner.setLimits("engine.rpm", GaugeLimits(high = 6000.0))
            assertEquals(6000.0, gaugeLimits("engine.rpm", scanner.tuning.value, null).high)
        }
    }

    @Test fun oneDamagedReadingDoesNotGrowTheScale() {
        assertNull(grownTop(listOf(9000.0), null))
        assertNull(grownTop(listOf(800.0, 9000.0), null))
        assertNull(grownTop(listOf(7000.0, 7000.0), null))
        assertEquals(8000.0, grownTop(listOf(800.0, 7100.0, 7300.0), null))
        assertNull(grownTop(listOf(7100.0, 7300.0), 8000.0))
    }

    // The driver's entry replaces the file's as a whole, so a red zone can be removed too.
    @Test fun theDriverWinsOverTheFile() {
        val file = VehicleFileReader().read("""{"format": 4, "id": "example.limits", "version": 1, "name": "Example", "source": "Test",
            "licence": "None", "gauges": {"engine.rpm": {"high": 6500, "redFrom": 5800}}}""")
        assertEquals(GaugeLimits(null, 6500.0, 5800.0), gaugeLimits("engine.rpm", Tuning(rpmTop = 9000.0), file))
        assertEquals(GaugeLimits(0.0, 7000.0), gaugeLimits("engine.rpm", Tuning(mapOf("engine.rpm" to GaugeLimits(0.0, 7000.0))), file))
        assertEquals(GaugeLimits(), gaugeLimits("engine.coolant", Tuning(), file))
    }
}

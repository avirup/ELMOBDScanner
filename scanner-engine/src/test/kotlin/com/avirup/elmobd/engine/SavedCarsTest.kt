package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.VehicleFile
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
            scanner.renameCar(assertNotNull(scanner.currentCar.value), " Mine ")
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

    @Test fun changedSoftwareIsReadAgain() = runTest {
        app { start(one) }
        app {
            start(replies + identity(CAR_ONE, "EXAMPLE-002") + ("0120" to "7E806412000000000"))
            assertEquals(1, asked("0120"))
            assertNull(source(fuel))
        }
        app { start(replies + identity(CAR_ONE, "EXAMPLE-002")); assertNull(source(fuel)) }
    }

    @Test fun aCarWithoutAVinReturnsOnlyAfterTheDriverConfirmedIt() = runTest {
        app {
            start(plain)
            assertNull(record)
            assertEquals(emptyMap(), scanner.cars.value)
            assertTrue(scanner.confirmCar())
            pass(1.seconds)
            scanner.choose(model)
        }
        app(model) {
            start(plain)
            assertEquals(CarIdentity.Provisional, scanner.identity.value)
            assertEquals(false, selected?.byApp)
            val id = assertNotNull(scanner.currentCar.value)
            // Another adapter, other software or another first page is not enough.
            start(plain, "CC:DD")
            assertNull(record)
            start(replies + identity(null, "EXAMPLE-002"))
            assertNull(record)
            start(plain + ("0100" to "7E806410008000001"))
            assertNull(record)
            start(plain, "CC:DD")
            assertTrue(scanner.confirmCar(id))
            start(plain, "CC:DD")
            assertEquals(id, scanner.currentCar.value)
            start(plain)
            assertEquals(id, scanner.currentCar.value)
            // It gives its VIN after all.
            start(one)
            assertEquals(id, scanner.currentCar.value)
            assertEquals(CAR_ONE, record?.vin)
        }
    }

    @Test fun confirmingAgainRestoresTheFileEvenWhenTheRecordIsUnchanged() = runTest {
        app(model) {
            start(plain)
            assertTrue(scanner.confirmCar())
            scanner.choose(model)
            val id = assertNotNull(scanner.currentCar.value)
            pass(1.seconds)
            start(plain - "0904")
            assertNull(record)
            assertNull(selected)
            assertTrue(scanner.confirmCar(id))
            pass(1.seconds)
            assertEquals(model, selected?.file)
            assertEquals(false, selected?.byApp)
        }
    }

    @Test fun twoCarsThatLookTheSameAreAsked() = runTest {
        app(model) {
            start(plain)
            assertTrue(scanner.confirmCar())
            scanner.choose(null)
            start(plain)
            assertNull(selected)
            assertTrue(scanner.declineCar())
            pass(1.seconds)
            assertNull(record)
            assertEquals(model, selected?.file)
            assertTrue(scanner.confirmCar())
            pass(1.seconds)
            assertEquals(2, scanner.cars.value?.size)
        }
        app(model) { start(plain); assertNull(record) }
    }

    @Test fun rejectingALookalikeDropsItsVinAndPagesBeforeConfirmation() = runTest {
        app {
            start(one)
            val original = assertNotNull(record).id
            start(plain)
            assertTrue(scanner.confirmCar(original))
            pass(1.seconds)
            start(plain - "0120")
            assertEquals(original, record?.id)
            assertEquals(Source.LocalCopy, source(fuel))
            val old = vehicle
            assertTrue(scanner.declineCar())
            assertNotSame(old, vehicle)
            assertEquals(CarIdentity.Provisional, scanner.identity.value)
            assertTrue(scanner.confirmCar())
            pass(1.seconds)
            assertNotEquals(original, record?.id)
            assertNull(assertNotNull(record).vin)
            assertNull(source(fuel))
            assertEquals(CAR_ONE, scanner.cars.value?.get(original)?.vin)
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
            assertNotNull(record)
            assertNull(selected)
        }
    }

    @Test fun aVinCannotBeConfirmedAway() = runTest {
        app {
            assertFalse(scanner.confirmCar())
            start(one)
            assertFalse(scanner.declineCar())
            val first = assertNotNull(scanner.currentCar.value)
            start(replies + identity(CAR_TWO))
            assertFalse(scanner.confirmCar(first))
            assertFalse(scanner.confirmCar("unknown"))
            // Not even when the car it does belong to was forgotten.
            scanner.forgetCar(assertNotNull(scanner.currentCar.value))
            assertFalse(scanner.confirmCar(first))
            // The VIN was lost this time, so the driver may link the car.
            start(plain)
            assertNull(record)
            assertTrue(scanner.confirmCar(first))
            pass(1.seconds)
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
            scanner.renameCar("one", "A".repeat(300_000))
            scanner.forgetCar("two")
            pass(1.seconds)
            assertEquals(StorageProblem.NotSaved, scanner.storageProblem.value)
            assertEquals(listOf(CarRecord("one")), store.load().cars)
            scanner.renameCar("one", "Mine")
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
            assertTrue(folder.delete())
            scanner.renameCar(assertNotNull(scanner.currentCar.value), "Mine")
            pass(1.seconds)
            assertNull(scanner.storageProblem.value)
        }
        app { assertEquals("Mine", scanner.cars.value?.values?.single()?.name) }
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
}

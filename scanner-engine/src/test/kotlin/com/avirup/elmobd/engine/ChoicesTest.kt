package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

// Which vehicle file and which main ECU are used, and what returns for a known car.
class ChoicesTest {
    private val model = file()
    private fun identity(vin: String?, calibration: String = "EXAMPLE-001") =
        mapOf("0904" to calibrationReply("7E8", calibration)) + if (vin != null) mapOf("0902" to vinReply("7E8", vin)) else emptyMap()
    private fun Bench.selected() = scanner.selectedFile.value

    private fun Bench.start(replies: Map<String, String>) {
        car(adapter, replies)
        scanner.connect(transports)
        pass(8.seconds)
    }

    @Test fun theAppSelectsAFittingFileAndSaysSo() = bench(model, file(id = "other.car", calibration = "OTHER")) {
        start(replies + identity(CAR_ONE))
        assertEquals(SelectedFile(model, byApp = true, noticeDue = true), selected())
        // Selecting it sends nothing by itself.
        assertEquals(0, asked("2101"))
        want(idle)
        pass(2.seconds)
        assertEquals(840.0, number(idle))
        scanner.noticeShown(assertNotNull(selected()))
        assertEquals(false, selected()?.noticeDue)
        // Not again for the same car, but the mark stays until the driver confirms.
        replug(replies + identity(CAR_ONE))
        assertEquals(SelectedFile(model, byApp = true, noticeDue = false), selected())
        scanner.choose(model)
        pass(1.seconds)
        assertEquals(false, selected()?.byApp)
        assertEquals(840.0, number(idle))
    }

    @Test fun rememberedNoFilePreventsEvenTheFirstManufacturerRead() = bench(model) {
        start(replies + identity(CAR_ONE))
        scanner.choose(null)
        pass(1.seconds)
        adapter.taken()
        want(idle, rpm)
        car(adapter, replies + identity(CAR_ONE))
        adapter.replies["0902"] = SimulatedAdapter.Answer(vinReply("7E8", CAR_ONE), 3.seconds)
        scanner.connect(transports)
        pass(8.seconds)
        assertNull(selected())
        assertEquals(0, asked("2101"))
        assertTrue(asked("010C") > 0)
    }

    @Test fun disconnectDoesNotLoseAnImmediateChoice() = bench(model) {
        start(replies + identity(CAR_ONE))
        scanner.choose(null)
        scanner.disconnect()
        pass(1.seconds)
        start(replies + identity(CAR_ONE))
        assertNull(selected())
    }

    @Test fun aSelectionAfterANonMatchNeedsANewNotice() = bench(model) {
        start(replies + identity(CAR_ONE))
        val previous = assertNotNull(selected())
        scanner.noticeShown(previous)
        replug(replies + identity(CAR_ONE, "OTHER"))
        assertNull(selected())
        replug(replies + identity(CAR_ONE))
        scanner.noticeShown(previous)
        assertEquals(true, selected()?.noticeDue)
    }

    @Test fun theOldCarsFileCannotSendWhileRecheckingIdentity() = bench {
        scanner.choose(model)
        want(idle)
        start(replies + identity(CAR_ONE))
        assertNotNull(number(idle))
        replug(replies + identity(CAR_TWO))
        assertEquals(0, asked("2101"))
        assertNull(selected())
    }

    @Test fun aMissedNoticeStaysDue() = bench(model) {
        start(replies + identity(CAR_ONE))
        replug(replies + identity(CAR_ONE))
        assertEquals(true, selected()?.noticeDue)
    }

    @Test fun anotherCarGetsItsOwnNotice() = bench(model) {
        start(replies + identity(CAR_ONE))
        scanner.noticeShown(assertNotNull(selected()))
        replug(replies + identity(CAR_TWO))
        assertEquals(SelectedFile(model, byApp = true, noticeDue = true), selected())
    }

    @Test fun nothingIsGuessed() {
        val wrong = listOf(listOf(model, file(id = "same.software")), listOf(file(calibration = "OTHER")), listOf(file("8")), emptyList())
        for (files in wrong) bench(*files.toTypedArray()) {
            start(replies + identity(CAR_ONE))
            assertNull(selected())
        }
        bench(model) {
            start(replies)
            assertNull(selected())
        }
    }

    @Test fun aLostCalibrationKeepsTheFileAndANewOneEndsIt() = bench(model) {
        start(replies + identity(CAR_ONE))
        replug(replies + ("0902" to vinReply("7E8", CAR_ONE)))
        assertEquals(model, selected()?.file)
        replug(replies + identity(CAR_ONE, "NEW-SOFTWARE"))
        assertEquals(CarIdentity.Known(CAR_ONE), scanner.identity.value)
        assertNull(selected())
    }

    @Test fun theDriversChoiceWins() = bench(model) {
        val own = file(id = "own.choice", calibration = "OTHER")
        scanner.choose(own)
        start(replies + identity(CAR_ONE))
        assertEquals(SelectedFile(own, byApp = false, noticeDue = false), selected())
        scanner.choose(null)
        pass(1.seconds)
        want(idle)
        pass(3.seconds)
        assertNull(selected())
        assertEquals(0, asked("2101"))
        replug(replies + identity(CAR_ONE))
        assertNull(selected())
    }

    private val own = file(id = "own.choice", calibration = "OTHER")

    @Test fun choicesReturnForAKnownCarOnly() = bench(model, own) {
        start(replies + identity(CAR_ONE))
        scanner.choose(own)
        pass(1.seconds)
        start(replies + identity(CAR_TWO))
        assertEquals(SelectedFile(model, byApp = true, noticeDue = true), selected())
        scanner.choose(null)
        pass(1.seconds)
        scanner.disconnect()
        assertNull(selected())
        pass(1.seconds)
        start(replies + identity(CAR_ONE))
        assertEquals(SelectedFile(own, byApp = false, noticeDue = false), selected())
        start(replies + identity(CAR_TWO))
        assertNull(selected())
        // A car without a VIN gets nothing back.
        start(replies + identity(null, "UNKNOWN"))
        scanner.choose(own)
        pass(1.seconds)
        start(replies + identity(null, "UNKNOWN"))
        assertNull(selected())
        // A choice made while disconnected replaces the remembered one.
        scanner.disconnect()
        pass(1.seconds)
        scanner.choose(model)
        start(replies + identity(CAR_ONE))
        assertEquals(SelectedFile(model, byApp = false, noticeDue = false), selected())
    }

    @Test fun choicesDoNotFollowToAnotherCar() = bench(own) {
        start(replies + identity(CAR_ONE))
        scanner.choose(own)
        pass(1.seconds)
        replug(replies + identity(CAR_TWO))
        assertNull(selected())
        replug(replies + identity(CAR_ONE))
        assertEquals(own, selected()?.file)
    }

    // The adapter already sits in the second car, but its VIN has not been read yet.
    @Test fun aChoiceBeforeTheVinIsReadIsNotSavedForTheOldCar() = bench {
        start(replies + identity(CAR_ONE))
        car(adapter, replies + identity(CAR_TWO))
        adapter.replies["0902"] = SimulatedAdapter.Answer(vinReply("7E8", CAR_TWO), 2.seconds)
        adapter.unplug()
        adapter.taken()
        while ("0902" !in adapter.received) delay(1)
        scanner.choose(model)
        pass(5.seconds)
        assertEquals(CarIdentity.Known(CAR_TWO), scanner.identity.value)
        assertEquals(model, selected()?.file)
        start(replies + identity(CAR_ONE))
        assertNull(selected())
    }

    // The gearbox answers first and reports the engine speed too.
    private val gearbox = "7E906410000100000"
    private val mainRpm = ValueKey(null, "engine.rpm")
    private val twoSpeeds = "7E904410C0FA0\r7E804410C1AF8"

    @Test fun onlyAnOfferedCandidateCanBeChosen() = bench {
        start(mapOf("0100" to "$gearbox\r7E806410000140000\r7EA06410000140000"))
        scanner.chooseMainEcu("7E9")
        pass(1.seconds)
        assertEquals(MainEcu.Open(setOf("7E8", "7EA")), scanner.mainEcu.value)
        scanner.chooseMainEcu("7EA")
        pass(1.seconds)
        assertEquals(MainEcu.Found("7EA", true), scanner.mainEcu.value)
    }

    @Test fun aChangeOfCarGetsOneRetryBudgetForMissingPages() = bench {
        start(replies + identity(CAR_ONE))
        replug(replies + identity(CAR_TWO) + ("0120" to "NO DATA"))
        assertEquals(2, asked("0120"))
        assertEquals(1, asked("0902"))
    }

    @Test fun aPageMissingOnBothCarsDoesNotGetAnotherBudget() = bench {
        val incomplete = replies - "0120"
        start(incomplete + identity(CAR_ONE))
        replug(incomplete + identity(CAR_TWO))
        assertEquals(2, asked("0120"))
        assertEquals(CarIdentity.Known(CAR_TWO), scanner.identity.value)
    }

    @Test fun aWishCanNameTheMainEcu() = bench {
        want(mainRpm, rpm)
        start(replies)
        assertEquals(MainEcu.Found("7E8", byDriver = false), scanner.mainEcu.value)
        assertEquals(1726.0, number(mainRpm))
        assertEquals(1726.0, number(rpm))
        want(mainRpm)
        pass(1.seconds)
        assertEquals(setOf(mainRpm), scanner.readings.value.keys)
        adapter.unplug()
        pass(500.milliseconds)
        assertSame(Evidence.NotAsked, scanner.readings.value.getValue(mainRpm).sample)
    }

    @Test fun theEngineIsTheMainEcuWhoeverAnswersFirst() = bench {
        want(mainRpm)
        start(mapOf("0100" to "$gearbox\r7E806410000140000", "010C" to twoSpeeds))
        assertEquals(MainEcu.Found("7E8", byDriver = false), scanner.mainEcu.value)
        assertEquals(1726.0, number(mainRpm))
    }

    @Test fun anOpenMainEcuWaitsForTheDriver() = bench {
        val two = mapOf("0100" to "$gearbox\r7E806410000100000", "010C" to twoSpeeds) + identity(CAR_ONE)
        want(mainRpm, rpm)
        start(two)
        assertEquals(MainEcu.Open(setOf("7E8", "7E9")), scanner.mainEcu.value)
        assertEquals(setOf(rpm), scanner.readings.value.keys)
        assertEquals(1726.0, number(rpm))
        scanner.chooseMainEcu("7E9")
        pass(2.seconds)
        assertEquals(MainEcu.Found("7E9", byDriver = true), scanner.mainEcu.value)
        assertEquals(1000.0, number(mainRpm))
        // The answer returns with the car, and a new car asks again.
        scanner.connect(transports)
        assertEquals(MainEcu.Open(emptySet()), scanner.mainEcu.value)
        pass(8.seconds)
        assertEquals(MainEcu.Found("7E9", byDriver = true), scanner.mainEcu.value)
        assertEquals(1000.0, number(mainRpm))
        replug(two + identity(CAR_TWO))
        assertEquals(MainEcu.Open(setOf("7E8", "7E9")), scanner.mainEcu.value)
        assertFalse(mainRpm in scanner.readings.value)
    }

    @Test fun theChosenMainEcuSettlesWhichVinCounts() = bench {
        start(mapOf("0100" to "$gearbox\r7E806410000100000",
            "0902" to vinReply("7E8", CAR_ONE) + "\r" + vinReply("7E9", CAR_TWO)))
        assertEquals(CarIdentity.Provisional, scanner.identity.value)
        scanner.chooseMainEcu("7E8")
        pass(1.seconds)
        assertEquals(CarIdentity.Known(CAR_ONE), scanner.identity.value)
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.GearRun
import com.avirup.elmobd.vehicles.Tuning
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest

class GearLearnerTest {
    private val box = listOf(140.0, 85.0, 58.0, 43.0, 35.0)

    // Feeds a drive as the app reads it, and returns every gearing that was believed on the way. "apart" reads engine
    // and road speed one after the other, as on an adapter without groups.
    private fun learn(drive: List<DriveMoment>, period: Double = 0.35, apart: Boolean = false, known: List<Double> = emptyList(),
                      learner: GearLearner = GearLearner()): List<List<Double>> {
        val every = (period / SimulatedDrive.STEP).roundToInt()
        fun points(offset: Int, value: (DriveMoment) -> Double) = drive.drop(offset).filterIndexed { i, _ -> i % every == 0 }
            .mapIndexed { i, moment -> HistoryPoint((moment.at * 1000).roundToInt().milliseconds + 1.milliseconds, value(moment), i > 0) }
        val rpm = points(0) { it.rpm }
        val speed = points(if (apart) every / 2 else 0) { it.speed }
        val believed = mutableListOf(known)
        for (i in 10..rpm.size step 5) {
            val from = maxOf(0, i - 20)
            if (learner.read(rpm.subList(from, i), speed.subList(minOf(from, speed.size), minOf(i, speed.size)))) believed += learner.gearing(believed.last())
        }
        return believed.distinct()
    }

    // Every gear that is shown must be the right one, at any time.
    private fun assertRight(believed: List<List<Double>>, real: List<Double>, note: String) {
        for (gearing in believed) for ((i, ratio) in gearing.withIndex())
            assertEquals(i, real.indices.minBy { abs(ratio / real[it] - 1) }, "$note $gearing")
    }

    @Test fun ordinaryDrivingTeachesEveryGear() {
        for (seed in 1..10) for (apart in listOf(false, true)) {
            val believed = learn(SimulatedDrive(box, seed).run(40), apart = apart)
            assertRight(believed, box, "$seed $apart")
            assertTrue(believed.last().size >= 3, "$seed $apart ${believed.last()}")
        }
        val six = listOf(128.0, 70.0, 46.0, 34.0, 27.5, 23.0)
        for (seed in 1..5) assertRight(learn(SimulatedDrive(six, seed).run(40)), six, "six $seed")
    }

    @Test fun uncertainDrivingTeachesNothing() {
        for (seed in 1..10) {
            assertEquals(listOf(emptyList()), learn(SimulatedDrive(emptyList(), seed).run(40)), "stepless $seed")
            assertEquals(listOf(emptyList()), learn(SimulatedDrive(box, seed, first = 1).run(40)), "always second $seed")
            // Too slow to see the short time in first gear.
            assertRight(learn(SimulatedDrive(box, seed).run(40), period = 1.6), box, "slow $seed")
            for (skipped in 1..3) assertRight(learn(SimulatedDrive(box, seed, skipped = skipped).run(40)), box, "skipped $skipped $seed")
        }
        assertEquals(listOf(emptyList()), learn(SimulatedDrive(box, 1).run(3)))
    }

    @Test fun aGearThatWasNotUsedStaysKnown() {
        val believed = learn(SimulatedDrive(box.take(3), 1).run(40), known = box)
        assertEquals(5, believed.last().size)
        assertRight(believed, box, "known")
    }

    @Test fun aLowerGearChangesTheNumbers() {
        val wrong = box.drop(1)
        val believed = learn(SimulatedDrive(box, 1).run(40), known = wrong)
        assertRight(listOf(believed.last()), box, "renumbered")
        assertTrue(believed.last().size >= 3)
    }

    @Test fun shortDrivesTogetherTeachTheGears() {
        // Each drive has one start and three steady stretches. No drive is sufficient alone.
        val ratios = listOf(0.0, 140.0, 140.0, 140.0, 85.0, 85.0, 85.0, 58.0, 58.0, 58.0, 0.0)
        fun points(scale: (Double) -> Double) = ratios.mapIndexed { i, ratio ->
            HistoryPoint((1 + i * 500).milliseconds, scale(ratio), i > 0)
        }
        repeat(5) { drive ->
            val store = CarStore(folder)
            val previous = store.load().cars.singleOrNull()?.tuning?.progress
            val learner = GearLearner()
            learner.follow(VehicleScope(), "7E8", previous)
            learner.read(points { it * 20 }, points { if (it == 0.0) 0.0 else 20.0 })
            val progress = assertNotNull(learner.progress())
            assertEquals((drive + 1) * 3, progress.runs.size)
            store.save(CarRecord("one", tuning = Tuning(progress = progress)))
            assertEquals(if (drive < 4) emptyList() else box.take(3), learner.gearing(emptyList()))
            learner.follow(VehicleScope(), "7E9", progress)
            assertNull(learner.progress())
        }
    }

    @Test fun anotherCarStartsAgain() {
        val learner = GearLearner()
        val car = VehicleScope()
        learner.follow(car, "7E8")
        assertTrue(learn(SimulatedDrive(box, 1).run(40), learner = learner).last().isNotEmpty())
        learner.follow(car, "7E8")
        assertTrue(learner.gearing(emptyList()).isNotEmpty())
        learner.follow(VehicleScope(), "7E8")
        assertEquals(emptyList(), learner.gearing(emptyList()))
    }

    private val folder = Files.createTempDirectory("gears").toFile()
    @AfterTest fun clean() { folder.deleteRecursively() }
    private val answers = mapOf("0100" to "7E806410000180001", "0120" to "7E806412000000000",
        "0902" to vinReply("7E8", CAR_ONE), "0904" to calibrationReply("7E8", "EXAMPLE-001"))
    private val wishes = setOf(ValueKey(null, GEAR), ValueKey(null, ENGINE_SPEED), ValueKey(null, ROAD_SPEED))

    private fun Bench.at(rpm: Double, speed: Double) {
        val engine = "%04X".format((rpm * 4).roundToInt())
        val road = "%02X".format(speed.toInt())
        for ((wire, text) in mapOf("010C" to "7E804410C$engine", "010D" to "7E803410D$road",
            "010C0D" to "7E806410C${engine}0D$road", "010D0C" to "7E806410D${road}0C$engine")) adapter.replies[wire] = SimulatedAdapter.Answer(text)
    }

    // Over the whole path: nothing is entered, and the next connection knows the gears.
    @Test fun learnedGearsReturnWithTheCarAndCanBeDeleted() = runTest {
        Bench(this, store = CarStore(folder)).run {
            pass(1.milliseconds)
            car(adapter, answers)
            at(850.0, 0.0)
            scanner.want(wishes)
            scanner.connect(transports, "AA:BB")
            pass(8.seconds)
            assertEquals(Gear(learning = true), scanner.gear())
            for ((i, moment) in SimulatedDrive(box, 1).run(30).withIndex()) if (i % 4 == 0) {
                at(moment.rpm, moment.speed)
                pass(200.milliseconds)
            }
            assertTrue(scanner.tuning.value.gearing.size >= 3, "${scanner.tuning.value}")
            scanner.disconnect()
            pass(3.seconds)
        }
        Bench(this, store = CarStore(folder)).run {
            pass(1.milliseconds)
            car(adapter, answers)
            at(2320.0, 40.0)
            scanner.want(wishes)
            scanner.connect(transports, "AA:BB")
            pass(8.seconds)
            assertEquals(Gear("3"), scanner.gear())
            assertEquals(listOf(GearSource.Learned), gearSources(scanner.capabilities.value, scanner.tuning.value, null))
            scanner.forgetGearing()
            assertEquals(Gear(learning = true), scanner.gear())
            assertEquals(emptyList(), scanner.cars.value?.values?.single()?.tuning?.gearing)
            assertNull(scanner.cars.value?.values?.single()?.tuning?.progress)
        }
    }

    private val unnamed = answers - "0902" - "0904"
    private fun Bench.drive(seed: Int, starts: Int) {
        for ((i, moment) in SimulatedDrive(box, seed).run(starts).withIndex()) if (i % 4 == 0) {
            at(moment.rpm, moment.speed)
            pass(200.milliseconds)
        }
    }
    private fun Bench.begin(address: String = "AA:BB") {
        pass(1.milliseconds)
        car(adapter, unnamed)
        at(850.0, 0.0)
        scanner.want(wishes)
        scanner.connect(transports, address)
        pass(8.seconds)
    }

    // A new adapter does not know the car, so it is confirmed again, often after driving off.
    @Test fun confirmingACarKeepsWhatItLearnedBefore() = runTest {
        var saved = emptyList<GearRun>()
        Bench(this, store = CarStore(folder)).run {
            begin()
            assertTrue(scanner.confirmCar())
            drive(1, 1)
            saved = assertNotNull(scanner.tuning.value.progress).runs
            scanner.disconnect()
            pass(3.seconds)
        }
        Bench(this, store = CarStore(folder)).run {
            begin("CC:DD")
            assertNull(scanner.currentCar.value)
            drive(2, 1)
            val now = assertNotNull(scanner.tuning.value.progress).runs
            val id = assertNotNull(scanner.cars.value).keys.single()
            repeat(2) { assertTrue(scanner.confirmCar(id)) }
            assertEquals(saved + now, scanner.tuning.value.progress?.runs)
            drive(3, 1)
            val all = assertNotNull(scanner.cars.value?.get(id)?.tuning?.progress).runs
            assertEquals(saved + now, all.take(saved.size + now.size))
            assertTrue(all.size > saved.size + now.size)
            // A forgotten car leaves nothing behind for the next stretch.
            scanner.forgetCar(id)
            drive(4, 1)
            assertTrue(assertNotNull(scanner.tuning.value.progress).runs.size < all.size)
        }
    }
}

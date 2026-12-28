package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.VehicleFileReader
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class GearResolverTest {
    private val gearing = listOf(140.0, 85.0, 58.0, 43.0, 35.0)
    private fun points(vararg values: Pair<Int, Double>) = values.map { (at, value) -> HistoryPoint(at.milliseconds, value, true) }
    private fun gear(rpm: List<HistoryPoint>, speed: List<HistoryPoint>, now: Int) = GearResolver.calculated(rpm, speed, now.milliseconds, gearing)

    @Test fun everyGearIsFoundFromTwoPairs() {
        for ((i, ratio) in gearing.withIndex())
            assertEquals(i + 1, gear(points(0 to 40 * ratio, 400 to 42 * ratio), points(0 to 40.0, 400 to 42.0), 500))
        // Read one after the other instead of together.
        assertEquals(3, gear(points(0 to 2320.0, 600 to 2380.0), points(300 to 40.0, 900 to 41.0), 1000))
    }

    @Test fun aChangeOrAPressedClutchShowsNothing() {
        val speed = points(0 to 40.0, 400 to 40.0)
        assertNull(gear(points(0 to 3400.0, 400 to 2320.0), speed, 500))
        assertNull(gear(points(0 to 2320.0, 400 to 1200.0), speed, 500))
        // The clutch was pressed after the last speed.
        assertNull(gear(points(0 to 2320.0, 400 to 2320.0, 800 to 1100.0), speed, 900))
        assertNull(gear(points(0 to 2320.0, 400 to 2700.0), speed, 500))
    }

    @Test fun oldSlowOrFewReadingsShowNothing() {
        val rpm = points(0 to 2320.0, 400 to 2320.0)
        val speed = points(0 to 40.0, 400 to 40.0)
        assertEquals(3, gear(rpm, speed, 2400))
        assertNull(gear(rpm, speed, 2401))
        assertNull(gear(rpm, speed.take(1), 500))
        assertNull(gear(emptyList(), speed, 500))
        assertNull(gear(rpm.take(1), speed, 500))
        // Engine and road speed too far apart.
        assertNull(gear(points(0 to 2320.0, 1300 to 2320.0), points(0 to 40.0, 400 to 40.0), 1400))
        assertNull(gear(points(0 to 700.0, 400 to 700.0), points(0 to 5.0, 400 to 5.0), 500))
        assertNull(gear(points(0 to 800.0, 400 to 800.0), points(0 to 0.0, 400 to 0.0), 500))
    }

    private val model = VehicleFileReader().read("""
        {"format": 4, "id": "example.gears", "version": 1, "name": "Example", "source": "Test", "licence": "None", "protocol": "6",
         "gearing": [140, 85, 58, 43, 35], "ecus": [{"address": "7E8", "calibrations": ["EXAMPLE-001"], "supports": ["0C", "0D"], "reads": [
           {"request": "2101", "bytes": 1, "values": [
             {"id": "transmission.gear", "name": "Gear", "width": 8, "states": {"1": "1", "2": "2", "3": "3"}, "confirmed": false}]}]}]}""")

    // 2,320 rpm at 40 km/h is third gear.
    private fun Bench.drive(code: String) {
        val answers = mapOf("0100" to "7E806410000180000", "010C" to "7E804410C2440", "010D" to "7E803410D28", "010C0D" to "7E806410C24400D28",
            "010D0C" to "7E806410D280C2440", "2101" to "7E8036101$code")
        car(adapter, answers)
        // Before connecting, so it belongs to this car.
        scanner.choose(model)
        scanner.want(setOf(ValueKey(null, GEAR), ValueKey(null, ENGINE_SPEED), ValueKey(null, ROAD_SPEED)))
        scanner.connect(transports)
        pass(8.seconds)
    }

    @Test fun theEcuComesFirst() = bench(model) {
        drive("02")
        assertEquals(Gear("2"), scanner.gear())
        assertEquals(listOf(GearSource.Ecu, GearSource.File), gearSources(scanner.capabilities.value, scanner.tuning.value, model))
    }

    @Test fun aCodeWithoutMeaningIsNoGear() = bench(model) {
        drive("00")
        assertEquals(Gear("3"), scanner.gear())
        scanner.disconnect()
        pass(5.seconds)
        assertEquals(Gear(), scanner.gear())
    }
}

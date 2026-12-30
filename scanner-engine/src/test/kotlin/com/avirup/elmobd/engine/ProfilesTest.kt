package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.ValuePlace
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*
import kotlin.time.measureTime
import kotlinx.coroutines.test.runTest

class ProfilesTest {
    // Reads the blocks and the known readings in turn, like the real polling, but without an adapter.
    private class Tape(private val car: SimulatedCar, seconds: Int, private val random: Random = Random(3), more: (Double) -> Map<String, List<Int>> = { emptyMap() }) {
        val replies = mutableListOf<RecordedReply>()
        init {
            var at = 0L
            var slow = 0L
            fun add(wire: String, raw: List<Int>) {
                replies += RecordedReply(1, at, at + 90, "7E8", wire, TripOutcome.Value, raw)
            }
            while (at < seconds * 1000L) {
                add("2101", car.block(at / 1000.0))
                at += random.nextLong(130, 210)
                for ((wire, raw) in more(at / 1000.0)) {
                    add(wire, raw)
                    at += random.nextLong(130, 210)
                }
                add("010C", (car.rpm(at / 1000.0) * 4).roundToInt().let { listOf(it / 256, it % 256) })
                add("010D", listOf(0))
                if (at >= slow) {
                    slow = at + 10_000
                    add("0105", listOf((car.coolant(at / 1000.0) + 40).roundToInt()))
                }
                at += random.nextLong(130, 210)
            }
        }
    }

    private fun place(byte: Int, width: Int = 8) = ValuePlace("7E8", "2101", byte * 8, width)
    private val replies = Tape(SimulatedCar { 0.0 }, 300).replies

    @Test fun aBlockIsSplitIntoItsValues() {
        val data = CandidateValues.of(listOf(replies))
        // The road speed and the constant.
        assertEquals(2, data.constantBytes)
        assertEquals(setOf(place(0, 16), place(3), place(5), place(8)), data.values.map { it.place }.toSet())
        // The copy of the engine speed is the same finding.
        assertEquals(listOf(place(0, 16), place(6, 16)), data.values.first { it.place.width == 16 }.places)
        assertEquals(setOf(ENGINE_SPEED, ROAD_SPEED, "engine.coolant"), data.known.map { it.measurement.id }.toSet())
    }

    @Test fun swappedBytesAndSwitchesAreRecognised() {
        val random = Random(5)
        val rows = (0 until 400).map { i ->
            val number = 2_000 + (1_500 * sin(i / 25.0)).toInt() + random.nextInt(6)
            // Two switches that never move together.
            val switches = 0x40 + (if (i / 60 % 2 == 1) 0x08 else 0) + (if (i / 45 % 2 == 1) 0x01 else 0)
            RecordedReply(1, i * 300L, i * 300L + 90, "7E8", "2103", TripOutcome.Value, listOf(number % 256, number / 256, switches, 100 + i / 30))
        }
        val found = CandidateValues.of(listOf(rows)).values.associateBy { it.place }
        val number = assertNotNull(found[ValuePlace("7E8", "2103", 0, 16, littleEndian = true)])
        assertEquals(Behaviour.Smooth, number.behaviour)
        assertEquals(Behaviour.OnOff, assertNotNull(found[ValuePlace("7E8", "2103", 20, 1)]).behaviour)
        assertNotNull(found[ValuePlace("7E8", "2103", 23, 1)])
        assertNotNull(found[ValuePlace("7E8", "2103", 24, 8)])
        assertEquals(4, found.size)
    }

    @Test fun knownReadingsAreFoundWithTheirFormula() = runTest {
        val found = profiles(CandidateValues.of(listOf(replies)))
        val rpm = found.matching(ENGINE_SPEED).first()
        assertEquals(place(0, 16), rpm.value.place)
        val match = rpm.follows.first()
        assertEquals(Formula(0.25, 0.0, FormulaKind.Usual), match.formula)
        assertTrue(match.share < 0.1, "${match.share}")
        assertFalse(match.drift)
        // The rival moves in the same way, but later and with coarser steps.
        val rival = found.values.first { it.value.place == place(8) }.follows.first()
        assertEquals(ENGINE_SPEED, rival.known.measurement.id)
        assertTrue(rival.delayMs >= 600, "${rival.delayMs}")

        val coolant = found.matching("engine.coolant").first()
        assertEquals(place(3), coolant.value.place)
        assertEquals(Formula(1.0, -40.0, FormulaKind.Usual), coolant.follows.first().formula)
        // It only rose.
        assertTrue(coolant.follows.first().drift)
        assertTrue(found.values.first { it.value.place == place(5) }.follows.isEmpty())
    }

    @Test fun aReadingThatHardlyChangedProvesNothing() = runTest {
        val found = profiles(CandidateValues.of(listOf(replies)))
        assertFalse(found.known.first { it.measurement.id == ROAD_SPEED }.tells)
        assertTrue(found.matching(ROAD_SPEED).isEmpty())
        // The car never moved, so nothing is said about it.
        assertTrue(found.values.all { it.changes == null })
        val idle = profiles(CandidateValues.of(listOf(replies.filter { it.sentMs < 9_000 })))
        assertTrue(idle.values.all { it.follows.isEmpty() })
    }

    @Test fun nothingIsComparedAcrossAGap() {
        val before = replies.filter { it.sentMs < 20_000 }
        val gap = RecordedReply(1, 20_000, 20_000, "", "", null, emptyList(), "Gap")
        val after = replies.filter { it.sentMs >= 40_000 }
        val moments = CandidateValues.of(listOf(before + gap + after)).values.first().moments
        val cut = moments.at.indexOfFirst { it >= 40_000 }
        assertNotEquals(moments.run[cut - 1], moments.run[cut])
        // Two recordings are never one either.
        val two = CandidateValues.of(listOf(before, before)).values.first().moments
        assertEquals(2, two.run.distinct().size)
        assertTrue(two.at.toList().zipWithNext().all { (a, b) -> b > a })
    }

    @Test fun noiseRarelyLooksLikeAReading() = runTest {
        val random = Random(9)
        // Values that wander slowly are the hardest, because everything in an engine drifts.
        val level = DoubleArray(76) { random.nextDouble(60.0, 190.0) }
        val noise = Tape(SimulatedCar { 0.0 }, 400) {
            for (i in level.indices) level[i] = (level[i] + random.nextDouble(-1.0, 1.0) * (1 + i % 38 / 6.0)).coerceIn(0.0, 255.0)
            mapOf("21A1" to level.take(38).map { it.toInt() }, "21A2" to level.drop(38).map { it.toInt() }, "21A3" to List(38) { random.nextInt(256) })
        }
        val found = profiles(CandidateValues.of(listOf(noise.replies))).values.filter { it.value.place.wire != "2101" }
        assertTrue(found.size > 60)
        val wrong = found.count { it.follows.isNotEmpty() }
        assertTrue(wrong <= found.size * 0.04, "$wrong of ${found.size}")
    }

    @Test fun tenMinutesOfTenBlocksAreFastEnough() = runTest {
        val random = Random(4)
        val long = Tape(SimulatedCar { 0.0 }, 600) { at ->
            (1..9).associate { block -> "21%02X".format(0x20 + block) to List(38) { (120 + 60 * sin(at / (it + 3) + block) + random.nextInt(4)).toInt() } }
        }
        val data = CandidateValues.of(listOf(long.replies))
        assertTrue(measureTime { profiles(data) }.inWholeSeconds < 10)
    }

    @Test fun hiddenValuesOfAVehicleFileAreFoundAtTheirPlace() = runTest {
        val file = BundledFiles.all.first { all -> all.ecus.any { ecu -> ecu.reads.any { it.confirmed.isNotEmpty() } } }
        val ecu = file.ecus.first()
        val reads = ecu.reads.filter { it.confirmed.isNotEmpty() }
        // A drive in which everything moves on its own. Each value is written where the file says.
        fun truth(id: String, at: Double) = when (id) {
            ENGINE_SPEED -> 2_000 + 1_100 * sin(at / 7)
            ROAD_SPEED -> 50 + 45 * sin(at / 19)
            "engine.coolant" -> 70 + 18 * sin(at / 45)
            "intake.temperature" -> 35 + 12 * sin(at / 31 + 1)
            "intake.throttle" -> 35 + 25 * sin(at / 4 + 2)
            else -> 60 + 30 * sin(at / 11 + PI)
        }
        val replies = mutableListOf<RecordedReply>()
        val standard = com.avirup.elmobd.core.MeasurementCatalogue.standard
        fun bytes(size: Int, fields: List<com.avirup.elmobd.core.Measurement>, at: Double): List<Int> {
            val data = IntArray(size)
            for (field in fields) {
                val raw = ((truth(field.id, at) - field.offset) * field.divisor / field.factor).roundToInt()
                val first = field.bit / 8
                if (field.width == 8) data[first] = raw
                else if (field.littleEndian) { data[first] = raw % 256; data[first + 1] = raw / 256 }
                else { data[first] = raw / 256; data[first + 1] = raw % 256 }
            }
            return data.toList()
        }
        var at = 0L
        while (at < 300_000) {
            for (read in reads) {
                replies += RecordedReply(1, at, at + 90, ecu.address, read.request.wire, TripOutcome.Value,
                    bytes(read.layout.bytes, read.layout.fields.filter { it.id in read.confirmed }, at / 1000.0))
                at += 170
            }
            for ((pid, layout) in standard.layouts) {
                if (layout.fields.none { field -> reads.any { field.id in it.confirmed } }) continue
                replies += RecordedReply(1, at, at + 90, ecu.address, "01%02X".format(pid), TripOutcome.Value, bytes(layout.bytes, layout.fields, at / 1000.0))
            }
            at += 170
        }
        val result = hiddenCheck(file, profiles(CandidateValues.of(listOf(replies))), reads.map { ecu.address to it.request.wire }.toSet())
        assertEquals(6, result.size)
        assertTrue(result.all { it.result == HiddenResult.Found }, "${result.map { it.id to it.result }}")
        // Without the block nothing was tested.
        val none = hiddenCheck(file, Profiles(emptyList(), emptyList(), 0), emptySet())
        assertTrue(none.all { it.result == HiddenResult.NotTested })
        // Without a file there is nothing to compare with.
        assertTrue(hiddenCheck(null, Profiles(emptyList(), emptyList(), 0), setOf("7E8" to "2101")).isEmpty())
    }

    @Test fun aRepeatedStandardReadingIsAnAnswerOnAnyCar() = runTest {
        val rows = (0 until 300).flatMap { i ->
            val warm = 90 + (40 * sin(i / 20.0)).roundToInt()
            listOf(RecordedReply(1, i * 500L, i * 500L + 90, "7E8", "22F405", TripOutcome.Value, listOf(warm)),
                RecordedReply(1, i * 500L + 200, i * 500L + 290, "7E8", "0105", TripOutcome.Value, listOf(warm)))
        }
        val result = hiddenCheck(null, profiles(CandidateValues.of(listOf(rows))), setOf("7E8" to "22F405")).single()
        assertEquals("engine.coolant", result.id)
        assertEquals(HiddenResult.Found, result.result)
    }

    @Test fun randomBytesFollowNothing() = runTest {
        // From pure noise to slow drifting, which looks like a match most easily.
        for (back in listOf(1.0, 0.1, 0.02, 0.0)) for (seed in 1..15) {
            val random = Random(seed)
            fun byte(pull: Double): List<Int> {
                var now = 0.0
                val all = List(600) { now += random.nextDouble() - 0.5 - now * pull; now }
                return all.map { (20 + 200 * (it - all.min()) / (all.max() - all.min())).toInt() }
            }
            val unknown = List(4) { byte(back) }
            val load = byte(0.05)
            val coolant = byte(0.0)
            val rows = (0 until 600).flatMap { i ->
                val at = i * 500L
                listOf(RecordedReply(1, at, at + 90, "7E8", "2101", TripOutcome.Value, unknown.map { it[i] }),
                    RecordedReply(1, at + 200, at + 290, "7E8", "010B", TripOutcome.Value, listOf(load[i])),
                    RecordedReply(1, at + 300, at + 390, "7E8", "0105", TripOutcome.Value, listOf(coolant[i])))
            }
            assertTrue(profiles(CandidateValues.of(listOf(rows))).values.all { it.follows.isEmpty() }, "$back $seed")
        }
    }
}

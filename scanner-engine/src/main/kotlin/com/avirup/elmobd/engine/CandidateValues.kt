package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.vehicles.ValuePlace
import kotlin.math.abs
import kotlin.math.sqrt

enum class Behaviour { OnOff, Steps, Smooth, Counter, Irregular }

// When something was read. "run" changes where the recording has a gap, so nothing is ever joined across one.
class Moments internal constructor(val at: LongArray, val run: IntArray) {
    val size get() = at.size
    // The usual time between two replies. Zero when there are too few.
    val usual: Long = (1 until at.size).filter { run[it] == run[it - 1] }.map { at[it] - at[it - 1] }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
}

// A standard reading that was recorded beside the blocks.
class KnownReading internal constructor(val measurement: Measurement, val moments: Moments, val values: DoubleArray) {
    val resolution get() = abs(measurement.factor / measurement.divisor)
}

// One changing value of a block. "places" starts with its own and goes on with those that always held the same.
class CandidateValue internal constructor(val places: List<ValuePlace>, val moments: Moments, val values: DoubleArray) {
    val place get() = places.first()
    val low = values.min()
    val high = values.max()
    val distinct = values.distinct().size
    val behaviour = behaviour()

    private fun behaviour(): Behaviour {
        if (distinct == 2) return Behaviour.OnOff
        val steps = (1 until values.size).filter { moments.run[it] == moments.run[it - 1] }.map { values[it] - values[it - 1] }
        val moved = steps.filter { it != 0.0 }.map { abs(it) }.sorted()
        if (moved.isEmpty()) return Behaviour.Steps
        val up = steps.count { it > 0 }
        val usual = moved[moved.size * 9 / 10]
        // Only the jump back to the start goes down.
        val counts = up >= steps.size * 0.8 && steps.filter { it < 0 }.let { back -> back.size <= steps.size * 0.1 && back.all { -it > (high - low) / 2 } }
        return when {
            counts -> Behaviour.Counter
            usual <= (high - low) * 0.15 || usual <= 1 && distinct >= 8 -> Behaviour.Smooth
            distinct <= 12 && moved.size <= steps.size * 0.4 -> Behaviour.Steps
            else -> Behaviour.Irregular
        }
    }
}

// Everything that changed in some recordings of one car, and the known readings beside it.
class CandidateValues internal constructor(val values: List<CandidateValue>, val known: List<KnownReading>, val constantBytes: Int) {
    private class Block(val ecu: String, val wire: String, val moments: Moments, val rows: List<List<Int>>) {
        fun byte(index: Int) = DoubleArray(rows.size) { rows[it][index].toDouble() }
    }

    companion object {
        // Far enough apart that two recordings are never compared.
        private const val APART = 3_600_000L
        // A single jump must not decide.
        private const val LEAP = 512.0

        fun of(recordings: List<List<RecordedReply>>, standard: MeasurementCatalogue = MeasurementCatalogue.standard): CandidateValues {
            val blocks = read(recordings)
            val found = mutableListOf<CandidateValue>()
            val known = mutableListOf<KnownReading>()
            var constant = 0
            for (block in blocks) {
                if (block.wire.startsWith("01")) known += readings(block, standard)
                else constant += split(block, found)
            }
            // Several ECUs can answer the same reading. The one read most often is used.
            val best = known.groupBy { it.measurement.id }.values.map { same -> same.maxBy { it.moments.size } }
            return CandidateValues(grouped(found), best, constant)
        }

        private fun read(recordings: List<List<RecordedReply>>): List<Block> {
            class Row(val at: Long, val run: Int, val bytes: List<Int>)
            val rows = linkedMapOf<Pair<String, String>, MutableList<Row>>()
            var start = 0L
            var run = 0
            for (recording in recordings) {
                run++
                var connection = 0
                var last = 0L
                for (reply in recording) {
                    if (reply.event != null || reply.connection != connection) run++
                    connection = reply.connection
                    last = maxOf(last, reply.receivedMs)
                    // The ECU puts its answer together when the request arrives.
                    if (reply.outcome == TripOutcome.Value) rows.getOrPut(reply.ecu to reply.wire) { mutableListOf() } += Row(start + reply.sentMs, run, reply.raw)
                }
                start += last + APART
            }
            return rows.map { (key, all) ->
                // A block that changed its length cannot be compared, so the usual length counts.
                val length = all.groupingBy { it.bytes.size }.eachCount().maxBy { it.value }.key
                val kept = all.filter { it.bytes.size == length }
                Block(key.first, key.second, Moments(LongArray(kept.size) { kept[it].at }, IntArray(kept.size) { kept[it].run }), kept.map { it.bytes })
            }
        }

        private fun readings(block: Block, standard: MeasurementCatalogue): List<KnownReading> {
            val layout = standard.layouts[block.wire.drop(2).toInt(16)]?.takeIf { it.bytes == block.rows.first().size } ?: return emptyList()
            val decoded = block.rows.map { layout.values(it) }
            return layout.fields.filter { it.unit != null }.mapNotNull { field ->
                val good = decoded.indices.filter { decoded[it][field.id] is MeasuredValue.Number }
                if (good.isEmpty()) null else KnownReading(field, Moments(LongArray(good.size) { block.moments.at[good[it]] },
                    IntArray(good.size) { block.moments.run[good[it]] }),
                    DoubleArray(good.size) { (decoded[good[it]][field.id] as MeasuredValue.Number).value })
            }
        }

        // Returns the number of bytes that never changed.
        private fun split(block: Block, found: MutableList<CandidateValue>): Int {
            val size = block.rows.first().size
            val bytes = List(size) { block.byte(it) }
            val changing = bytes.indices.filter { i -> bytes[i].any { it != bytes[i][0] } }.toSet()
            val used = mutableSetOf<Int>()
            fun add(bit: Int, width: Int, values: DoubleArray, reversed: Boolean = false) {
                found += CandidateValue(listOf(ValuePlace(block.ecu, block.wire, bit, width, reversed)), block.moments, values)
            }
            class Pair(val first: Int, val reversed: Boolean, val strength: Double)
            val pairs = changing.filter { it + 1 in changing }.flatMap { i ->
                listOf(false, true).map { Pair(i, it, if (it) carry(bytes[i + 1], bytes[i], block.moments) else carry(bytes[i], bytes[i + 1], block.moments)) }
            }
            for (pair in pairs.filter { it.strength > 0 }.sortedByDescending { it.strength }) {
                if (pair.first in used || pair.first + 1 in used) continue
                used += listOf(pair.first, pair.first + 1)
                val high = bytes[if (pair.reversed) pair.first + 1 else pair.first]
                val low = bytes[if (pair.reversed) pair.first else pair.first + 1]
                add(pair.first * 8, 16, DoubleArray(high.size) { high[it] * 256 + low[it] }, pair.reversed)
            }
            for (i in changing - used) {
                val bits = bits(bytes[i])
                if (bits.isEmpty()) add(i * 8, 8, bytes[i])
                for (bit in bits) add(i * 8 + bit, 1, DoubleArray(bytes[i].size) { (bytes[i][it].toInt() shr (7 - bit) and 1).toDouble() })
            }
            return size - changing.size
        }

        // How clearly two bytes are one number, or zero. When the high byte goes up by one, the low byte of a real pair falls
        // back. During fast changes that cannot be seen. Then the low byte must jump with the high one and be quiet otherwise.
        private fun carry(high: DoubleArray, low: DoubleArray, moments: Moments): Double {
            if (low.distinct().size < 8) return 0.0
            val rough = roughness(high, low, moments)
            if (rough < 0.6) return 3 - rough
            val still = mutableListOf<Double>()
            val jumps = mutableListOf<Double>()
            val wraps = mutableListOf<Double>()
            for (i in 1 until high.size) {
                if (moments.run[i] != moments.run[i - 1]) continue
                val up = high[i] - high[i - 1]
                val side = low[i] - low[i - 1]
                if (up == 0.0) still += abs(side) else jumps += abs(side)
                if (abs(up) == 1.0) wraps += -up * side
            }
            if (jumps.size < 3) return 0.0
            val wrap = if (wraps.size >= 5) wraps.average() else 0.0
            // Noise also gives a high average sometimes, but never a steady one.
            val spread = sqrt(wraps.sumOf { (it - wrap) * (it - wrap) } / wraps.size.coerceAtLeast(1))
            if (wrap >= 64 && wrap * sqrt(wraps.size.toDouble()) > 2.5 * spread) return 1 + wrap / 255
            val jump = jumps.average()
            return if (still.size >= 5 && jump >= 40 && still.sorted()[still.size / 2] < jump * 0.35) jump / 255 else 0.0
        }

        // Whether the low byte makes the number smoother than the high byte alone. That shows a pair during fast changes too,
        // when the high byte moves by several steps between two replies. Another byte beside it makes the number rougher.
        private fun roughness(high: DoubleArray, low: DoubleArray, moments: Moments): Double {
            var both = 0.0
            var alone = 0.0
            var count = 0
            for (i in 1 until high.size - 1) {
                if (moments.run[i - 1] != moments.run[i + 1] || high[i - 1] == high[i] && high[i] == high[i + 1]) continue
                val share = (moments.at[i] - moments.at[i - 1]).toDouble() / (moments.at[i + 1] - moments.at[i - 1])
                fun off(bytes: DoubleArray) = bytes[i] - bytes[i - 1] - (bytes[i + 1] - bytes[i - 1]) * share
                both += minOf(abs(off(high) * 256 + off(low)), LEAP)
                alone += minOf(abs(off(high) * 256), LEAP)
                count++
            }
            return if (count < 8 || alone == 0.0) 1.0 else both / alone
        }

        // The changing bits of a byte that holds separate switches, or nothing when it is a number. Switches rarely change together.
        private fun bits(values: DoubleArray): List<Int> {
            val raw = values.map { it.toInt() }
            val mask = raw.fold(0) { all, value -> all or (value xor raw[0]) }
            val changing = (0..7).filter { mask shr (7 - it) and 1 == 1 }
            if (changing.size == 1) return changing
            val flips = raw.zipWithNext { a, b -> Integer.bitCount(a xor b) }.filter { it > 0 }
            // A number that moves up and down by one also flips single bits, but never each of its bits alone.
            val alone = raw.zipWithNext { a, b -> a xor b }.filter { Integer.bitCount(it) == 1 }.fold(0) { all, bit -> all or bit }
            return if (flips.size >= 3 && alone == mask && flips.count { it == 1 } >= flips.size * 0.8) changing else emptyList()
        }

        private fun grouped(all: List<CandidateValue>): List<CandidateValue> {
            val groups = mutableListOf<MutableList<CandidateValue>>()
            for (value in all) {
                val group = groups.find { it.first().sameAs(value) }
                if (group != null) group += value else groups += mutableListOf(value)
            }
            return groups.map { group -> if (group.size == 1) group[0] else CandidateValue(group.map { it.place }, group[0].moments, group[0].values) }
        }

        private fun CandidateValue.sameAs(other: CandidateValue): Boolean {
            if (place.width != other.place.width || low != other.low || high != other.high) return false
            if (moments === other.moments) return values.contentEquals(other.values)
            // Read at other times, so only what held still between two replies can be compared.
            var next = 0
            var same = 0
            val seen = mutableSetOf<Double>()
            var compared = 0
            for (i in values.indices) {
                while (next < other.values.size && other.moments.at[next] < moments.at[i]) next++
                if (next == 0 || next == other.values.size || other.moments.run[next] != other.moments.run[next - 1]) continue
                if (other.values[next] != other.values[next - 1]) continue
                compared++
                if (values[i] == other.values[next]) same++
                seen += values[i]
            }
            return compared >= 10 && seen.size >= 2 && same >= compared * 0.98
        }
    }
}

// A guess in the form of a reading, so that every screen can show it. The unit is "raw" as long as no formula is known.
fun ValuePlace.measurement(name: String, formula: Formula? = null, unit: String? = null) =
    Measurement("playground.value", name, bit, width, unit?.takeIf { formula != null } ?: "raw", factor = formula?.factor ?: 1.0,
        offset = formula?.offset ?: 0.0, littleEndian = littleEndian)

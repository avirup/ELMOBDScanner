package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.CheckKind
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.HiddenRun
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Outcome
import com.avirup.elmobd.vehicles.SealedBlock
import com.avirup.elmobd.vehicles.ValuePlace
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.math.abs
import kotlin.random.Random

// A value that the experiment hides. "words" recognise its name in a reply. "item" is what the driver can switch, and
// null for a standard reading.
private class Hidden(val id: String, val words: Regex, val item: String? = null)

// Every car has some of the standard readings. The two switches only count where a vehicle file lists them.
private val hidden = listOf(
    Hidden("intake.map", Regex("manifold|\\bmap\\b|intake pressure|boost")),
    Hidden("intake.maf", Regex("air ?flow|\\bmaf\\b|air mass|mass air")),
    Hidden("engine.load", Regex("\\bload\\b")),
    Hidden("engine.coolant", Regex("coolant|water temp|engine temp|\\bect\\b")),
    Hidden("intake.temperature", Regex("intake air|air temp|intake temp|charge temp|\\biat\\b")),
    Hidden("intake.throttle", Regex("throttle|\\btps\\b")),
    Hidden("lights.highBeam", Regex("(high|main|full) beam"), "highBeam"),
    Hidden("climate.airConditioning", Regex("air[ -]?con|\\ba/?c\\b|compressor"), "airConditioning"))
// Related to a hidden value, but not the value itself.
private val related = Regex("volt|closed|idle switch|target|request")
private fun Hidden.names(meaning: Meaning) = meaning.name.lowercase().let { words.containsMatchIn(it) && !related.containsMatchIn(it) }

private val standard get() = MeasurementCatalogue.standard
private val sealedWires: Set<String> by lazy {
    standard.layouts.filterValues { layout -> layout.fields.any { field -> hidden.any { it.item == null && it.id == field.id } } }
        .keys.map { RequestItem.standard(it).wire }.toSet()
}
private val String.isStandard get() = startsWith("01")
// A number that repeats a standard reading would give it away.
private val String.repeatsStandard get() = length == 6 && startsWith("22F4")
private val RecordedReply.name get() = "$ecu/$wire"

// Adds the block that holds the hidden readings. It gets a row whenever one of them arrives, and starts again after a gap.
internal fun List<RecordedReply>.masked(mask: SealedBlock?): List<RecordedReply> {
    if (mask == null) return this
    val last = mutableMapOf<String, List<Int>>()
    var connection = 0
    return flatMap { reply ->
        if (reply.event != null || reply.connection != connection) last.clear()
        connection = reply.connection
        if (reply.outcome != TripOutcome.Value || reply.ecu != mask.ecu || reply.wire !in mask.readings) return@flatMap listOf(reply)
        last[reply.wire] = reply.raw
        if (last.size < mask.readings.size) listOf(reply)
        else listOf(reply, RecordedReply(reply.connection, reply.sentMs, reply.receivedMs, mask.ecu, mask.request, reply.outcome, mask.readings.flatMap { last.getValue(it) }))
    }
}

// Takes the hidden readings out and puts the invented blocks in. A decoy holds the replies of another block at other times.
internal fun List<RecordedReply>.sealed(run: HiddenRun): List<RecordedReply> {
    val all = masked(run.mask)
    val rows = all.filter { it.outcome == TripOutcome.Value && it.name in run.decoys.values }.groupBy { it.name }
    val next = mutableMapOf<String, Int>()
    return all.filter { it.wire !in sealedWires && !it.wire.repeatsStandard }.flatMap { reply ->
        if (reply.outcome != TripOutcome.Value) listOf(reply) else listOf(reply) + run.decoys.filterValues { it == reply.name }.keys.map { decoy ->
            val same = rows.getValue(reply.name)
            val index = next.merge(decoy, 1, Int::plus)!! - 1
            RecordedReply(reply.connection, reply.sentMs, reply.receivedMs, reply.ecu, decoy.substringAfter('/'), reply.outcome,
                same[(index + (same.size * SHIFT).toInt()) % same.size].raw)
        }
    }
}

private const val SHIFT = 0.37
private const val DECOYS = 2
// Fewer hidden values would say nothing.
private const val FEWEST = 3

// A new run. The hidden readings go into one invented block, and others are made from the blocks that change the most.
// It needs no vehicle file. Null when too few of the readings changed in the recordings.
fun hiddenRun(id: String, now: Long, llm: String, car: String, file: VehicleFile?, replies: List<List<RecordedReply>>): HiddenRun? {
    val random = Random(id.hashCode())
    val all = replies.flatten().filter { it.outcome == TripOutcome.Value }
    // One ECU, because its readings are put together into one answer.
    val (ecu, readings) = all.filter { it.wire in sealedWires }.groupBy { it.ecu }.mapValues { (_, own) ->
        own.groupBy { it.wire }.filterValues { rows -> rows.size >= 8 && rows.map { it.raw }.distinct().size >= 4 }.keys.toList()
    }.maxByOrNull { it.value.size } ?: return null
    if (readings.size < FEWEST) return null

    val blocks = all.filter { !it.wire.isStandard && !it.wire.repeatsStandard }.groupBy { it.name }
    val taken = (blocks.keys + file?.ecus.orEmpty().flatMap { one -> one.reads.map { "${one.address}/${it.request.wire}" } }).toMutableSet()
    // It looks like the car's own blocks.
    fun invent(like: String): String {
        val wide = like.substringAfter('/').startsWith("22")
        // Identity blocks lie elsewhere.
        val free = (if (wide) (0x1000..0x4FFF).map { "22%04X".format(it) } else (0x20..0x7F).map { "21%02X".format(it) })
            .map { "${like.substringBefore('/')}/$it" }.filter { it !in taken }
        return free.random(random).also { taken += it }
    }
    val mask = invent("$ecu/${blocks.keys.firstOrNull { it.startsWith("$ecu/") }?.substringAfter('/') ?: "21"}")
        .let { SealedBlock(ecu, it.substringAfter('/'), readings.shuffled(random)) }
    val sources = blocks.entries.sortedByDescending { it.value.map { row -> row.raw }.distinct().size }.map { it.key }.take(DECOYS)
    return HiddenRun(id, now, llm, sources.ifEmpty { listOf(mask.name) }.associateBy { invent(it) }, Findings(car), mask = mask)
}

// Where the mask holds each reading.
private fun SealedBlock.places(): List<Pair<Measurement, ValuePlace>> {
    var at = 0
    return readings.flatMap { wire ->
        val layout = standard.layouts.getValue(wire.drop(2).toInt(16))
        val start = at
        at += layout.bytes * 8
        layout.fields.map { it to ValuePlace(ecu, request, start + it.bit, it.width, it.littleEndian) }
    }
}

enum class SealedResult { Named, OtherPlace, OtherName, Missing }

// "called" is the name in the reply. "error" compares its formula with the hidden reading. Null when it gave none.
class SealedAnswer(val id: String, val name: String, val place: ValuePlace, val result: SealedResult, val called: String?, val level: Level?, val error: Double?, val unit: String?)

// "wrong" counts false discoveries: an invented block, a wrong position or a wrong name. Other names cannot be judged.
class HiddenScore(val answers: List<SealedAnswer>, val wrongPossible: Int, val wrongLikely: Int, val rounds: Int, val minutes: Int) {
    val named get() = answers.count { it.result == SealedResult.Named }
    val proved get() = answers.count { it.result == SealedResult.Named && it.level == Level.Likely }
    // Two of three, because not every car hides the same number.
    val needed get() = (answers.size * 2 + 2) / 3
    val passed get() = answers.isNotEmpty() && named >= needed && rounds in 1..ROUNDS && wrongLikely == 0

    companion object {
        const val ROUNDS = 4
    }
}

// Opens the sealed answers. "replies" are the recordings as they are, with the hidden readings.
suspend fun hiddenScore(run: HiddenRun, file: VehicleFile?, replies: List<List<RecordedReply>>): HiddenScore {
    val data = CandidateValues.of(replies.map { it.masked(run.mask) })
    val profiles = profiles(data)
    val places = run.mask?.places().orEmpty() +
        file?.ecus.orEmpty().flatMap { ecu -> ecu.reads.flatMap { read -> read.layout.fields.map { it to ValuePlace(ecu.address, read.request.wire, it.bit, it.width, it.littleEndian) } } }
    val all = run.found.values.flatMap { value -> value.meanings.map { Named(it, value, score(it, value)) } }.filter { it.score.level != Level.RuledOut }
    val wrong = all.filter { it.value.place.block in run.decoys }.toMutableSet()
    val answers = hidden.mapNotNull { kind ->
        // What this car does not report was not hidden either.
        val known = places.filter { it.first.id == kind.id }.takeIf { kind.item != null || run.mask?.places().orEmpty().any { one -> one.first.id == kind.id } }.orEmpty()
        val (field, place) = known.firstOrNull() ?: return@mapNotNull null
        // Values that are always equal are the same finding. A block of the car can hold the reading as well, and nobody
        // knows where, so a value that follows the hidden reading is right too.
        val equal = known.flatMap { (_, at) -> data.values.find { at in it.places }?.places ?: listOf(at) } +
            profiles.matching(kind.id).flatMap { it.value.places }.filter { it.block !in run.invented }
        val own = known.map { it.second }
        val named = all.filter { kind.names(it.meaning) && it.value.place.block !in run.decoys }
        // The file does not confirm what the driver can switch. There a passed test decides, whatever the file says.
        val right = named.filter { it.value.place in equal || kind.item != null && it.meaning.followed(kind.item, run.found) }
        // Only where the reading certainly is. Another value may follow it and still be something else.
        val here = all.filter { it.value.place in own && !kind.names(it.meaning) }
        wrong += named - right.toSet()
        if (kind.item == null) wrong += here
        val best = (right.ifEmpty { named.ifEmpty { here } }).maxByOrNull { it.score.points ?: 100 }
        val result = when {
            right.isNotEmpty() -> SealedResult.Named
            named.isNotEmpty() -> SealedResult.OtherPlace
            here.isNotEmpty() -> SealedResult.OtherName
            else -> SealedResult.Missing
        }
        SealedAnswer(kind.id, field.name, place, result, best?.meaning?.name, best?.score?.level,
            right.firstOrNull { it.meaning.factor != null }?.let { error(it, data, kind.id) }, field.unit)
    }
    return HiddenScore(answers, wrong.count { it.score.level == Level.Possible }, wrong.count { it.score.level == Level.Likely || it.score.level == Level.Known },
        run.rounds, ((run.driverMs + 30_000) / 60_000).toInt())
}

private class Named(val meaning: Meaning, val value: FoundValue, val score: Score)

private fun Meaning.followed(item: String, found: Findings) = results.any { result -> result.outcome == Outcome.Passed && result.check == CheckKind.FollowsSwitch &&
    found.tests.find { it.id == result.test }?.steps?.any { it.item == item } == true }

private fun error(named: Named, data: CandidateValues, id: String): Double? {
    val reading = data.known.find { it.measurement.id == id } ?: return null
    val series = data.values.find { named.value.place in it.places } ?: return null
    val formula = Formula(named.meaning.factor ?: return null, named.meaning.offset ?: 0.0)
    val errors = series.moments.at.indices.mapNotNull { i -> reading.at(series.moments.at[i])?.let { abs(formula.of(series.values[i]) - it) } }
    return if (errors.isEmpty()) null else errors.average()
}

// The whole experiment: every run passes, and enough of them with different LLMs.
fun passes(runs: List<Pair<HiddenRun, HiddenScore>>): Boolean =
    runs.size >= 3 && runs.all { it.second.passed } && runs.map { it.first.llm.trim().lowercase() }.distinct().size >= 2

// To share. Null when a private ID is in a name that was typed.
fun hiddenReport(runs: List<Pair<HiddenRun, HiddenScore>>, privateIds: Collection<String>): String? = buildString {
    appendLine("# Playground hidden readings, format 1")
    runs.forEachIndexed { index, (run, score) ->
        appendLine("run ${index + 1} | ${run.llm} | ${if (score.passed) "passed" else "not passed"} | rounds ${score.rounds} | minutes ${score.minutes}")
        appendLine("named ${score.named} of ${score.answers.size} | proved ${score.proved} | wrong at possible ${score.wrongPossible} | wrong at likely ${score.wrongLikely}")
        for (answer in score.answers) appendLine("${answer.id} | ${answer.result.name} | ${answer.called ?: "-"} | ${answer.level?.name ?: "-"} | " +
            (answer.error?.let { "mean error ${plainNumber(it)} ${answer.unit.orEmpty()}" } ?: "no formula"))
    }
    appendLine("all runs: ${if (passes(runs)) "passed" else "not passed"}")
}.takeUnless { PrivateBytes(privateIds).isIn(it) }

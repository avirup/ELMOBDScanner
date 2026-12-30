package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.CheckKind
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.HiddenRun
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Outcome
import com.avirup.elmobd.vehicles.ValuePlace
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.math.abs
import kotlin.random.Random

// A value that the experiment hides. "words" recognise its name in a reply. "item" is what the driver can switch, and
// null for a standard reading.
private class Hidden(val id: String, val words: Regex, val item: String? = null)

private val hidden = listOf(
    Hidden("intake.map", Regex("manifold|\\bmap\\b|intake pressure|boost")),
    Hidden("engine.coolant", Regex("coolant|water temp|engine temp|\\bect\\b")),
    Hidden("intake.temperature", Regex("intake air|air temp|intake temp|charge temp|\\biat\\b")),
    Hidden("intake.throttle", Regex("throttle|\\btps\\b")),
    Hidden("lights.highBeam", Regex("(high|main|full) beam"), "highBeam"),
    Hidden("climate.airConditioning", Regex("air[ -]?con|\\ba/?c\\b|compressor"), "airConditioning"))
// Related to a hidden value, but not the value itself.
private val related = Regex("volt|closed|idle switch|target|request")
private fun Hidden.names(meaning: Meaning) = meaning.name.lowercase().let { words.containsMatchIn(it) && !related.containsMatchIn(it) }

private val sealedWires: Set<String> by lazy {
    MeasurementCatalogue.standard.layouts.filterValues { layout -> layout.fields.any { field -> hidden.any { it.item == null && it.id == field.id } } }
        .keys.map { RequestItem.standard(it).wire }.toSet()
}

// Takes the hidden readings out and puts the decoys in. A decoy holds the replies of a real block at other times.
internal fun List<RecordedReply>.sealed(decoys: Map<String, String>): List<RecordedReply> {
    val rows = filter { it.outcome == TripOutcome.Value && "${it.ecu}/${it.wire}" in decoys.values }.groupBy { "${it.ecu}/${it.wire}" }
    val next = mutableMapOf<String, Int>()
    return filter { it.wire !in sealedWires }.flatMap { reply ->
        val name = "${reply.ecu}/${reply.wire}"
        if (reply.outcome != TripOutcome.Value) listOf(reply) else listOf(reply) + decoys.filterValues { it == name }.keys.map { decoy ->
            val all = rows.getValue(name)
            val index = next.merge(decoy, 1, Int::plus)!! - 1
            RecordedReply(reply.connection, reply.sentMs, reply.receivedMs, reply.ecu, decoy.substringAfter('/'), reply.outcome,
                all[(index + (all.size * SHIFT).toInt()) % all.size].raw)
        }
    }
}

private const val SHIFT = 0.37
private const val DECOYS = 2

// A new run with invented blocks from those that change the most.
fun hiddenRun(id: String, now: Long, llm: String, car: String, file: VehicleFile, replies: List<List<RecordedReply>>): HiddenRun {
    val random = Random(id.hashCode())
    val recorded = replies.flatten().filter { it.outcome == TripOutcome.Value && it.wire.startsWith("21") }.groupBy { "${it.ecu}/${it.wire}" }
    val taken = (recorded.keys + file.ecus.flatMap { ecu -> ecu.reads.map { "${ecu.address}/${it.request.wire}" } }).toMutableSet()
    val decoys = recorded.entries.sortedByDescending { it.value.map { row -> row.raw }.distinct().size }.take(DECOYS).associate { (name, _) ->
        // Identity blocks lie higher.
        val free = (0x20..0x7F).map { "${name.substringBefore('/')}/21%02X".format(it) }.filter { it !in taken }
        free.random(random).also { taken += it } to name
    }
    return HiddenRun(id, now, llm, decoys, Findings(car))
}

// What a test may read in a run. The invented blocks look like any other.
fun List<Block>.with(decoys: Map<String, String>): List<Block> = this + decoys.mapNotNull { (decoy, real) ->
    find { "${it.ecu}/${it.request.wire}" == real }?.let { it.copy(request = RequestItem(it.request.service, decoy.substringAfter('/').drop(2).toInt(16))) }
}

// The car is only asked for real blocks.
fun PlannedRun.real(offered: List<Block>, decoys: Map<String, String>): PlannedRun =
    PlannedRun(test, blocks.map { block -> decoys["${block.ecu}/${block.request.wire}"]?.let { real -> offered.find { "${it.ecu}/${it.request.wire}" == real } } ?: block }.distinct(),
        steps, order, stepMs, part, parts)

enum class SealedResult { Named, OtherPlace, OtherName, Missing }

// "called" is the name in the reply. "error" compares its formula with the hidden reading. Null when it gave none.
class SealedAnswer(val id: String, val name: String, val place: ValuePlace, val result: SealedResult, val called: String?, val level: Level?, val error: Double?, val unit: String?)

// "wrong" counts false discoveries: an invented block, a wrong position or a wrong name. Other names cannot be judged.
class HiddenScore(val answers: List<SealedAnswer>, val wrongPossible: Int, val wrongLikely: Int, val rounds: Int, val minutes: Int) {
    val named get() = answers.count { it.result == SealedResult.Named }
    val proved get() = answers.count { it.result == SealedResult.Named && it.level == Level.Likely }
    val passed get() = named >= NEEDED && rounds in 1..ROUNDS && wrongLikely == 0

    companion object {
        const val NEEDED = 4
        const val ROUNDS = 4
    }
}

// Opens the sealed answers. "replies" are the recordings as they are, with the hidden readings.
fun hiddenScore(run: HiddenRun, file: VehicleFile, replies: List<List<RecordedReply>>): HiddenScore {
    val data = CandidateValues.of(replies)
    val places = file.ecus.flatMap { ecu -> ecu.reads.flatMap { read -> read.layout.fields.map { it to ValuePlace(ecu.address, read.request.wire, it.bit, it.width, it.littleEndian) } } }
    val all = run.found.values.flatMap { value -> value.meanings.map { Named(it, value, score(it, value)) } }.filter { it.score.level != Level.RuledOut }
    val wrong = all.filter { it.value.place.block in run.decoys }.toMutableSet()
    val answers = hidden.mapNotNull { kind ->
        val (field, place) = places.find { it.first.id == kind.id } ?: return@mapNotNull null
        // Values that are always equal are the same finding.
        val equal = data.values.find { place in it.places }?.places ?: listOf(place)
        val named = all.filter { kind.names(it.meaning) && it.value.place.block !in run.decoys }
        // The file does not confirm what the driver can switch. There a passed test decides, whatever the file says.
        val right = named.filter { it.value.place in equal || kind.item != null && it.meaning.followed(kind.item, run.found) }
        val here = all.filter { it.value.place in equal && !kind.names(it.meaning) }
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
    val known = data.known.find { it.measurement.id == id } ?: return null
    val series = data.values.find { named.value.place in it.places } ?: return null
    val formula = Formula(named.meaning.factor ?: return null, named.meaning.offset ?: 0.0)
    val errors = series.moments.at.indices.mapNotNull { i -> known.at(series.moments.at[i])?.let { abs(formula.of(series.values[i]) - it) } }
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

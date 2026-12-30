package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.CheckResult
import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.Energy
import com.avirup.elmobd.vehicles.ExportMark
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Origin
import com.avirup.elmobd.vehicles.PlaygroundActions
import com.avirup.elmobd.vehicles.ReplyReader
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.TestRules
import com.avirup.elmobd.vehicles.ValuePlace
import com.avirup.elmobd.vehicles.VehicleDetails
import com.avirup.elmobd.vehicles.VehicleFile
import java.math.BigDecimal
import java.math.MathContext

// The text for an LLM. "left" counts values that did not fit. "text" is null when a private ID was still found in it.
class LlmPackage(val mark: ExportMark, val text: String?, val left: Int)

// What an export is made of. "engine" is all that it says about the car.
class LlmContents(val replies: List<List<RecordedReply>>, val profiles: Profiles, val findings: Findings, val engine: VehicleDetails? = null,
                  val file: VehicleFile? = null, val red: Double? = null, val privateIds: Collection<String> = emptyList())

// Values that the vehicle file does not confirm enter the loop with the meaning from the file.
fun Findings.with(file: VehicleFile): Findings {
    val known = values.flatMap { it.meanings }.map { it.id }.toSet()
    val added = file.ecus.flatMap { ecu -> ecu.reads.flatMap { read ->
        read.layout.fields.filter { it.id !in read.confirmed && it.id.replace('.', '_') !in known }.map { field ->
            ValuePlace(ecu.address, read.request.wire, field.bit, field.width, field.littleEndian) to
                Meaning(field.id.replace('.', '_'), field.name.take(TestRules.NAME), 50, "Listed as not checked", Origin.File,
                    factor = (field.factor / field.divisor).takeIf { field.unit != null }, offset = field.offset.takeIf { field.unit != null }, unit = field.unit,
                    states = field.states.mapKeys { it.key.toString() })
        }
    } }
    if (added.isEmpty()) return this
    val places = (values.map { it.place } + added.map { it.first }).distinct()
    return copy(values = places.map { place -> FoundValue(place, values.find { it.place == place }?.meanings.orEmpty() + added.filter { it.first == place }.map { it.second }) })
}

fun llmPackage(id: String, now: Long, contents: LlmContents): LlmPackage {
    val writer = LlmWriter(id, contents)
    val sizes = writer.blocks.associate { it.name to it.bytes }
    var values = writer.values
    // The least useful ones are at the end. Lines that belong to a meaning only go when nothing else helps.
    var text = writer.text(values)
    while (values.isNotEmpty() && text.length > (if (values.last().second) LONGEST else AIM)) {
        values = values.dropLast(maxOf(1, values.size / 20))
        text = writer.text(values)
    }
    val safe = text.length <= LONGEST && !PrivateBytes(contents.privateIds).isIn(text)
    return LlmPackage(ExportMark(id, now, sizes), text.takeIf { safe }, writer.values.size - values.size)
}

private const val AIM = 60_000
private const val LONGEST = 200_000
private const val MOMENTS = 16

// Always the same number format, because another program reads it (R27).
internal fun plainNumber(number: Double): String = if (number == 0.0) "0" else BigDecimal(number).round(MathContext(6)).stripTrailingZeros().toPlainString()

private class LlmWriter(private val id: String, private val contents: LlmContents) {
    class Block(val name: String, val bytes: Int, val example: List<Int?>, val hidden: Set<Int>)

    private val ids = PrivateBytes(contents.privateIds)
    private val profiles = contents.profiles
    private val findings = contents.findings
    val blocks: List<Block> = contents.replies.flatten().filter { it.outcome == TripOutcome.Value && !it.wire.startsWith("01") }
        .groupBy { "${it.ecu}/${it.wire}" }.map { (name, all) ->
            val size = all.groupingBy { it.raw.size }.eachCount().maxBy { it.value }.key
            val rows = all.filter { it.raw.size == size }
            // A byte that was private once is private in every reply.
            val hidden = rows.map { it.raw }.distinct().flatMap { raw -> ids.hide(raw).withIndex().filter { it.value == null }.map { it.index } }.toSet()
            Block(name, size, rows.last().raw.mapIndexed { i, byte -> byte.takeIf { i !in hidden } }, hidden)
        }

    // The same moments for every value, spread evenly, so that an LLM can compare the columns.
    private val moments: List<Long> = profiles.known.maxByOrNull { it.moments.size }?.moments?.let { all ->
        if (all.size == 0) emptyList() else (0 until MOMENTS).map { all.at[(all.size - 1) * it / (MOMENTS - 1)] }.distinct()
    }.orEmpty()

    // Confirmed by the vehicle file or promoted, so nothing is left to find out.
    private fun isKnown(profile: ValueProfile) = profile.value.places.any { it in confirmed.keys }
    private val confirmed: Map<ValuePlace, String> by lazy {
        contents.file?.ecus.orEmpty().flatMap { ecu -> ecu.reads.flatMap { read -> read.layout.fields.filter { it.id in read.confirmed }
            .map { ValuePlace(ecu.address, read.request.wire, it.bit, it.width, it.littleEndian) to it.name } } }.toMap() +
            findings.values.mapNotNull { value -> value.meanings.find { it.promoted }?.let { value.place to it.name } }
    }

    // Each line, and whether it belongs to a meaning.
    val values: List<Pair<String, Boolean>> = profiles.values.filter { profile -> profile.value.places.none(::isPrivate) }
        .map { profile -> Triple(profile, profile.value.places.any { place -> findings.values.any { it.place == place } }, isKnown(profile)) }
        .filter { !it.third }
        .sortedWith(compareBy({ !it.second }, { it.first.follows.isEmpty() || it.first.follows.first().drift }, { it.first.value.behaviour.ordinal }))
        .map { (profile, named, _) -> line(profile) to named }

    private fun isPrivate(place: ValuePlace): Boolean {
        val hidden = blocks.find { it.name == place.block }?.hidden ?: return false
        return (place.byte..(place.bit + place.width - 1) / 8).any { it in hidden }
    }

    private fun where(place: ValuePlace) = "${place.ecu} ${place.wire} bit=${place.bit} width=${place.width}" + if (place.littleEndian) " littleEndian" else ""

    private fun line(profile: ValueProfile) = buildString {
        val value = profile.value
        append(where(value.place)).append(" | ").append(value.behaviour.name).append(" | raw ").append(plainNumber(value.low)).append(" to ").append(plainNumber(value.high))
        append(" | ").append(value.distinct).append(" different | ").append(plainNumber(profile.changesPerMinute)).append(" changes a minute")
        profile.changes?.takeIf { it != Changes.Both }?.let { append(" | changes only while ").append(it.name.lowercase()) }
        if (profile.neighbours > 1) append(" | ${profile.neighbours} similar side by side")
        if (value.places.size > 1) append(" | always equal to ").append(value.places.drop(1).joinToString("; ", transform = ::where))
        for (match in profile.follows.take(3)) {
            append(" | follows ").append(match.known.measurement.id).append(" = raw*").append(plainNumber(match.formula.factor))
            if (match.formula.offset != 0.0) append(if (match.formula.offset < 0) "" else "+").append(plainNumber(match.formula.offset))
            append(", mean error ").append(plainNumber(match.error))
            if (match.drift) append(", weak because both only drifted")
        }
        append(" | samples ").append(moments.joinToString(" ") { at -> nearest(value.moments, value.values, at) })
    }

    private fun nearest(all: Moments, values: DoubleArray, at: Long): String {
        val after = all.at.binarySearch(at).let { if (it >= 0) it else -it - 1 }
        val best = listOf(after - 1, after).filter { it in values.indices }.minByOrNull { kotlin.math.abs(all.at[it] - at) }
        return if (best == null || kotlin.math.abs(all.at[best] - at) > 3_000) "-" else plainNumber(values[best])
    }

    fun text(values: List<Pair<String, Boolean>>) = buildString {
        appendLine("# Playground export, format ${ReplyReader.FORMAT}, id $id")
        appendLine(TASK)
        appendLine("\n# The car")
        appendLine(listOfNotNull(contents.engine?.energy?.let { "fuel: ${fuel(it)}" }, contents.engine?.cylinders?.let { "$it cylinders" },
            contents.engine?.engineCc?.let { "$it cc" }).joinToString(", ").ifEmpty { "Nothing else is known." })
        appendLine("\n# Blocks. Bit 0 is the highest bit of byte 0. XX is a private byte and not available.")
        for (block in blocks) appendLine("${block.name.replace('/', ' ')}: ${block.bytes} bytes, last reply ${block.example.joinToString(" ") { it?.let { byte -> "%02X".format(byte) } ?: "XX" }}")
        if (confirmed.isNotEmpty()) {
            appendLine("\n# Already known, no work needed")
            for ((place, name) in confirmed) appendLine("${where(place)} | $name")
        }
        appendLine("\n# Known readings. The samples of all lists were taken at the same ${moments.size} moments. - means not read then.")
        for (known in profiles.known) appendLine("${known.measurement.id} (${known.measurement.name}, ${known.measurement.unit}) | " +
            "${plainNumber(known.values.min())} to ${plainNumber(known.values.max())}${if (known.tells) "" else ", hardly changed"} | samples " +
            moments.joinToString(" ") { nearest(known.moments, known.values, it) })
        appendLine("\n# Values that changed. ${profiles.constantBytes} bytes never changed. ${this@LlmWriter.values.size - values.size} less useful values are left out.")
        for ((line, _) in values) appendLine(line)
        results()
        actions()
        reply()
        appendLine(ReplyReader.EXPORT_END)
    }

    private fun fuel(energy: Energy) = energy.name.lowercase()

    private fun StringBuilder.results() {
        val open = findings.values.filter { value -> value.meanings.any { !it.promoted } && blocks.any { it.name == value.place.block } && !isPrivate(value.place) }
        if (open.isEmpty()) return
        appendLine("\n# Meanings so far, with the results of the tests in this car. Drop those that failed and refine the rest.")
        for (value in open) for (meaning in value.meanings) {
            append(where(value.place)).append(" | ").append(meaning.id).append(" | ").append(meaning.name)
            if (meaning.origin == Origin.Llm) append(" | your probability ${meaning.probability}") else append(" | from a list for a similar car, not checked")
            meaning.factor?.let { append(" | raw*${plainNumber(it)}+${plainNumber(meaning.offset ?: 0.0)} ${meaning.unit.orEmpty()}") }
            if (meaning.contradicted) append(" | contradicted by an older recording")
            score(meaning, value).let { append(" | score ${it.points ?: it.level.label.lowercase()}") }
            append(if (meaning.results.isEmpty()) " | not tested" else meaning.results.joinToString("") { " | " + it.words() })
            appendLine()
        }
    }

    private fun CheckResult.words() = "${check.name} ${outcome.name.lowercase()}, $clean of $rounds rounds" +
        (error?.let { ", error ${plainNumber(it)}" } ?: "") +
        (if (rivals.isEmpty() && readings.isEmpty()) "" else ", the same did " + (rivals.take(4).map(::where) + readings).joinToString("; ")) + (note?.let { ", $it" } ?: "")

    private fun StringBuilder.actions() {
        appendLine("\n# What the driver can be asked to do. Nothing else is allowed.")
        for (item in PlaygroundActions.all + findings.own) appendLine(describe(item))
        val top = contents.red?.let { "below ${it.toInt()}" } ?: "at most ${TestRules.SAFE_RPM.toInt()}"
        appendLine("""
            |hold: {"step":"hold","reading":"engine.rpm","min":2000,"max":2500,"seconds":5}. Only in the condition revving. $top rpm, 1 to ${TestRules.LONGEST_HOLD} seconds.
            |drive: {"step":"drive","speeds":[20,40,60],"seconds":300} or "gears":[2,3,4]. Only in the condition moving, at most ${TestRules.FASTEST} km/h. The driver just drives normally.
            |wait: {"step":"wait","seconds":30} or {"step":"wait","reading":"engine.coolant","min":80}
            |switch: {"step":"switch","item":"highBeam"} is on and off again. The app repeats it at least 5 times.
            |select: {"step":"select","item":"blower","options":["0","1","2"]}. change: {"step":"change","item":"tyrePressure","direction":"down","amount":3,"label":"front left"}.
            |enter: {"step":"enter","item":"fuelLevel"} asks the driver to type a number.
            |Conditions: ${Condition.entries.joinToString { name(it) }}. A moving test has only drive and wait.
            |Checks: followsSwitch for a switch, onePerOption for a select, matchesTyped for an enter, followsKnown with "reading" and "error", same when the value must not react.
            |"during" is the number of the step, from 0.""".trimMargin())
    }

    private fun name(condition: Condition) = condition.name.replaceFirstChar { it.lowercase() }
    private fun describe(item: ActionItem) = "${item.id}: ${item.name} | ${item.steps.joinToString { it.name.lowercase() }} | ${item.conditions.joinToString(transform = ::name)}" +
        (if (item.options.isEmpty()) "" else " | options ${item.options.joinToString()}") +
        (if (item.min == null) "" else " | ${plainNumber(item.min!!)} to ${plainNumber(item.max ?: 0.0)} ${item.unit}") +
        (if (StepKind.Change in item.steps) " | at most ${plainNumber(item.change ?: 0.0)} up or down" else "")

    private fun StringBuilder.reply() {
        val block = blocks.firstOrNull() ?: return
        appendLine("\n# Your reply. One JSON object in one code block, exactly in this form. This sample shows the form only, not an answer.")
        appendLine("At most ${ReplyReader.VALUES} values, ${ReplyReader.MEANINGS} meanings for a value, ${ReplyReader.TESTS} tests, ${TestRules.STEPS} steps in a test. " +
            "Names have at most ${TestRules.NAME} characters. Each meaning has its own id. probability is 0 to 100. factor, offset and unit are optional: value = raw*factor+offset. states is optional, such as {\"0\":\"Off\"}.")
        appendLine(sampleReply(id, block.name.substringBefore('/'), block.name.substringAfter('/')))
    }
}

private val TASK = """
    |You help to find out what the data of a car's engine computer means. An app recorded the values below and did the arithmetic.
    |Name what each value probably is, with a probability for each meaning, and design tests that tell the meanings apart.
    |The app guides the driver through the tests and judges them on new data. Your probability is only a starting guess.
    |Work on the values that can be explained. Leave out those you cannot say anything about. Prefer several short tests.
    |For every meaning say what a test should show, also when the value must stay the same. The driver does not see this text.""".trimMargin()

// The export and the tests share this one, so that the format that is asked for is always the one that is read.
internal fun sampleReply(id: String, ecu: String, wire: String) = """
    |{
    |  "format": ${ReplyReader.FORMAT},
    |  "export": "$id",
    |  "values": [
    |    { "ecu": "$ecu", "request": "$wire", "bit": 0, "width": 8, "littleEndian": false,
    |      "meanings": [
    |        { "id": "blower", "name": "Blower speed", "probability": 60, "why": "Four steps, only while standing", "states": { "0": "Off" } },
    |        { "id": "wiper", "name": "Wiper speed", "probability": 30, "why": "Few steps" }
    |      ] }
    |  ],
    |  "tests": [
    |    { "condition": "idle", "repeat": 3,
    |      "steps": [
    |        { "step": "select", "item": "blower", "options": ["0", "1", "2", "3"] },
    |        { "step": "select", "item": "wipers", "options": ["off", "slow", "fast"] }
    |      ],
    |      "expect": [
    |        { "meaning": "blower", "during": 0, "check": "onePerOption" },
    |        { "meaning": "blower", "during": 1, "check": "same" },
    |        { "meaning": "wiper", "during": 1, "check": "onePerOption" },
    |        { "meaning": "wiper", "during": 0, "check": "same" }
    |      ] }
    |  ]
    |}""".trimMargin()

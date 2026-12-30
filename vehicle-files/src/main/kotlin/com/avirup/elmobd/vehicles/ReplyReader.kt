package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.ManufacturerReads
import com.avirup.elmobd.core.Measurement
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

// The whole reply is unusable. The message is for the driver.
class ReplyError(message: String) : IllegalArgumentException(message)

// What is left of a reply after the checks. "refused" says for each other item why.
class Reply(val export: String, val values: List<FoundValue>, val tests: List<GuidedTest>, val refused: List<String>)

@Serializable
private class MeaningJson(val id: String, val name: String, val probability: Int, val why: String = "", val factor: Double? = null,
                          val offset: Double? = null, val unit: String? = null, val states: Map<String, String> = emptyMap())

@Serializable
private class ValueJson(val ecu: String, val request: String, val bit: Int, val width: Int, val littleEndian: Boolean = false, val meanings: List<MeaningJson>)

@Serializable
private class TestJson(val condition: Condition, val repeat: Int = 1, val steps: List<TestStep>, val expect: List<Expectation>)

// Reads what an LLM wrote. Nothing in it is trusted, and it can never hold a request to the car.
class ReplyReader(private val findings: Findings, private val items: List<ActionItem> = PlaygroundActions.all + findings.own, private val red: Double? = null) {
    // More than the reader needs is not an error, because it changes nothing.
    private val json = Json { ignoreUnknownKeys = true }

    fun read(text: String): Reply {
        if (text.length > MAX_BYTES || text.encodeToByteArray().size > MAX_BYTES) throw ReplyError("The reply is too large")
        // The export ends with a sample reply. It must not be taken for an answer when both were pasted.
        val answer = text.substringAfterLast(EXPORT_END)
        if (answer.isBlank() && EXPORT_END in text) throw ReplyError("This is the export, not the reply")
        val found = objects(answer).toList()
        val body = found.lastOrNull { "\"export\"" in it && "\"format\"" in it }
            ?: throw ReplyError(if ('{' in text) "The reply is not complete. Ask for it again in one code block." else "There is no reply in this text")
        val root = try {
            checkVehicleJson(body)
            json.parseToJsonElement(body) as JsonObject
        } catch (failure: IllegalArgumentException) {
            throw ReplyError("The reply cannot be read: " + safeMessage(failure.message.orEmpty().lineSequence().first()).take(120))
        }
        val format = (root["format"] as? JsonPrimitive)?.intOrNull
        if (format != FORMAT) throw ReplyError(if (format != null && format > FORMAT) "The reply has a newer format" else "The reply has an unknown format")
        val mark = (root["export"] as? JsonPrimitive)?.content?.let { id -> findings.exports.find { it.id == id } }
            ?: throw ReplyError("The reply does not belong to an export of this car")
        val refused = mutableListOf<String>()
        val values = values(items(root, "values", VALUES, refused), mark, refused)
        val names = values.flatMap { it.meanings }.map { it.id } + findings.values.flatMap { it.meanings }.map { it.id }
        val tests = tests(items(root, "tests", TESTS, refused), mark.id, names.toSet(), refused)
        return Reply(mark.id, values, tests, refused)
    }

    private fun items(root: JsonObject, key: String, most: Int, refused: MutableList<String>): List<JsonElement> {
        val all = root[key] ?: return emptyList()
        if (all !is JsonArray) throw ReplyError("\"$key\" is not a list")
        if (all.size > most) refused += "Only the first $most $key are used"
        return all.take(most)
    }

    // One wrong item never costs the others.
    private inline fun <reified J, T : Any> each(all: List<JsonElement>, title: String, refused: MutableList<String>, build: (Int, J) -> T): List<T> =
        all.mapIndexedNotNull { index, item ->
            try {
                build(index, json.decodeFromJsonElement<J>(item))
            } catch (failure: IllegalArgumentException) {
                refused += "$title ${index + 1}: " + failure.message.orEmpty().lineSequence().first().substringBefore(" for type with").filterNot { it.isISOControl() }.take(160)
                null
            }
        }

    private fun values(all: List<JsonElement>, mark: ExportMark, refused: MutableList<String>): List<FoundValue> {
        val used = mutableSetOf<String>()
        val places = mutableSetOf<ValuePlace>()
        return each<ValueJson, FoundValue>(all, "Value", refused) { _, value ->
            ManufacturerReads.parse(value.request)
            val place = ValuePlace(value.ecu, value.request, value.bit, value.width, value.littleEndian)
            val size = requireNotNull(mark.blocks[place.block]) { "this block was not in the export" }
            require(value.width in 1..32 && value.bit >= 0 && value.bit.toLong() + value.width <= size * 8L) { "the position is outside the block" }
            require(places.add(place)) { "listed twice" }
            require(value.meanings.size in 1..MEANINGS) { "needs 1 to $MEANINGS meanings" }
            val meanings = value.meanings.map { meaning(it, place) }
            require(meanings.map { it.id }.distinct().size == meanings.size && meanings.none { it.id in used }) { "a meaning has an ID that is already used" }
            // The same ID may only come back for the same value.
            require(meanings.none { m -> findings.meaning(m.id)?.let { it.first.place != place } == true }) { "a meaning has the ID of another value" }
            used += meanings.map { it.id }
            FoundValue(place, meanings)
        }
    }

    private fun meaning(meaning: MeaningJson, place: ValuePlace): Meaning {
        require(ids.matches(meaning.id)) { "a meaning has an invalid ID" }
        require(TestRules.isName(meaning.name)) { "a name is empty or too long" }
        require(meaning.probability in 0..100) { "a probability is not between 0 and 100" }
        require(meaning.unit == null || meaning.unit.length <= 12 && TestRules.isName(meaning.unit)) { "a unit is empty or too long" }
        require(meaning.factor == null && meaning.offset == null || meaning.unit != null) { "a formula needs a unit" }
        require(meaning.states.size <= 32 && meaning.states.all { (code, label) -> code.toLongOrNull() != null && TestRules.isName(label) }) { "the states are not usable" }
        // The same checks as for a vehicle file.
        Measurement("playground.value", meaning.name, place.bit, place.width, meaning.unit ?: "raw", factor = meaning.factor ?: 1.0,
            offset = meaning.offset ?: 0.0, littleEndian = place.littleEndian)
        return Meaning(meaning.id, meaning.name.trim(), meaning.probability, meaning.why.filterNot { it.isISOControl() }.take(TestRules.REASON),
            factor = meaning.factor, offset = meaning.offset, unit = meaning.unit, states = meaning.states)
    }

    private fun tests(all: List<JsonElement>, export: String, names: Set<String>, refused: MutableList<String>): List<GuidedTest> =
        each<TestJson, GuidedTest>(all, "Test", refused) { index, test ->
            val made = GuidedTest("$export-${index + 1}", test.condition, test.repeat, test.steps, test.expect)
            require(test.expect.all { it.meaning in names }) { "it expects something of an unknown meaning" }
            TestRules.problem(made, items, red)?.let { throw IllegalArgumentException(it) }
            made
        }

    // Every complete object of the text, not those inside another one. An LLM writes sentences and code blocks around it.
    private fun objects(text: String) = sequence {
        var start = -1
        var depth = 0
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '\\') i++ else if (c == '"') quoted = false
            } else when (c) {
                '"' -> if (depth > 0) quoted = true
                '{' -> if (depth++ == 0) start = i
                '}' -> if (depth > 0 && --depth == 0) yield(text.substring(start, i + 1))
            }
            i++
        }
    }

    companion object {
        const val FORMAT = 1
        const val EXPORT_END = "# End of the export"
        const val MAX_BYTES = 256 * 1024
        const val VALUES = 64
        const val TESTS = 20
        const val MEANINGS = 5
        private val ids = Regex("[A-Za-z][A-Za-z0-9_]{0,39}")
    }
}

// Adds an accepted reply. A meaning that exists keeps its results, and its text and probability become the new ones.
// A changed formula starts without results, because they were measured with the old one. What is Known stays as it is.
// One that was contradicted can be corrected, and keeps its promotion only if it still means the same.
fun Findings.with(reply: Reply): Findings {
    val places = (values.map { it.place } + reply.values.map { it.place }).distinct()
    val merged = places.map { place ->
        val old = values.find { it.place == place }?.meanings.orEmpty()
        val new = reply.values.find { it.place == place }?.meanings.orEmpty()
        FoundValue(place, (old.map { it.id } + new.map { it.id }).distinct().map { id ->
            val before = old.find { it.id == id }
            val now = new.find { it.id == id }
            when {
                now == null -> checkNotNull(before)
                before == null -> now
                before.stillKnown -> before
                before.factor != now.factor || before.offset != now.offset -> now.copy(origin = before.origin)
                else -> now.copy(origin = before.origin, contradicted = before.contradicted, results = before.results,
                    promoted = before.promoted && now.name == before.name && now.unit == before.unit && now.states == before.states)
            }
        })
    }
    return copy(values = merged, tests = reply.tests + tests.filter { old -> reply.tests.none { it.id == old.id } }.take(ReplyReader.TESTS))
}

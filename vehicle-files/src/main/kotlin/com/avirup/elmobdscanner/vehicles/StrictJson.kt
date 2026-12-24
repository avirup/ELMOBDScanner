package com.avirup.elmobdscanner.vehicles

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken

class VehicleFileException(message: String) : IllegalArgumentException(message)

internal fun reject(message: String): Nothing = throw VehicleFileException(message)
internal fun ensure(ok: Boolean, message: () -> String) { if (!ok) reject(message()) }

private fun JsonReader.value(depth: Int): JsonElement {
    ensure(depth <= 6) { "The file is nested too deeply" }
    return when (peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().also {
            beginObject()
            while (hasNext()) {
                val name = nextName()
                ensure(!it.has(name)) { "'$name' appears twice in one place" }
                it.add(name, value(depth + 1))
            }
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().also {
            beginArray()
            while (hasNext()) it.add(value(depth + 1))
            endArray()
        }
        JsonToken.NUMBER -> JsonPrimitive(nextString().toDouble().also { ensure(it.isFinite()) { "A number is too large" } })
        JsonToken.STRING -> JsonPrimitive(nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(nextBoolean())
        JsonToken.NULL -> { nextNull(); JsonNull.INSTANCE }
        else -> reject("Not a valid JSON file")
    }
}

internal fun readObject(json: String): Part {
    val root = try {
        JsonReader(json.reader()).use {
            val value = it.value(0)
            ensure(it.peek() == JsonToken.END_DOCUMENT) { "The file has text after the end" }
            value
        }
    } catch (e: VehicleFileException) {
        throw e
    } catch (_: Exception) {
        reject("Not a valid JSON file")
    }
    return Part(root as? JsonObject ?: reject("Expected one JSON object"), "")
}

// Reads one object and names the exact place of a problem. A property nobody asked for is
// an error, so a spelling mistake or a feature from a newer format cannot be ignored silently.
internal class Part(private val data: JsonObject, private val path: String) {
    private val known = mutableSetOf<String>()
    private fun at(key: String) = if (path.isEmpty()) key else "$path.$key"
    fun fail(key: String, problem: String): Nothing = reject("${at(key)}: $problem")

    fun has(key: String): Boolean { known += key; return data.has(key) }
    private fun get(key: String): JsonElement {
        known += key
        return data.get(key) ?: fail(key, "is missing")
    }

    fun finish() {
        val extra = data.keySet() - known
        if (extra.isNotEmpty()) fail(extra.first().take(40), "is not part of format 2")
    }

    fun text(key: String, max: Int = 80, label: Boolean = false): String = checkText(key, get(key), max, label)
    private fun checkText(key: String, value: JsonElement, max: Int, label: Boolean = false): String {
        val s = (value as? JsonPrimitive)?.takeIf { it.isString }?.asString ?: fail(key, "must be text")
        if (s.isBlank() || s != s.trim() || s.length > max) fail(key, "must be 1 to $max characters without outer spaces")
        if (s.any { it.isISOControl() || it == '\u2028' || it == '\u2029' || Character.getType(it) == Character.FORMAT.toInt() })
            fail(key, "contains hidden characters")
        // Labels end up in CSV files, where these would start a spreadsheet formula.
        if (label && s.first() in "=+-@") fail(key, "cannot start with ${s.first()}")
        return s
    }
    fun match(key: String, pattern: Regex, expected: String): String =
        text(key).also { if (!pattern.matches(it)) fail(key, "must be $expected") }
    fun choice(key: String, options: Collection<String>): String =
        text(key).also { if (it !in options) fail(key, "must be one of ${options.joinToString()}") }
    fun flag(key: String, default: Boolean = false): Boolean = if (!has(key)) default else
        (get(key) as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean ?: fail(key, "must be true or false")

    fun number(key: String): Double =
        (get(key) as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble ?: fail(key, "must be a number")
    fun number(key: String, range: ClosedFloatingPointRange<Double>): Double =
        number(key).also { if (it !in range) fail(key, "must be ${range.start} to ${range.endInclusive}") }
    fun whole(key: String, range: LongRange): Long = asWhole(key, number(key), range)
    fun whole(key: String, range: IntRange): Int = whole(key, range.first.toLong()..range.last.toLong()).toInt()
    private fun asWhole(key: String, n: Double, range: LongRange): Long {
        if (n != Math.rint(n) || n < range.first || n > range.last)
            fail(key, "must be a whole number from ${range.first} to ${range.last}")
        return n.toLong()
    }

    private fun list(key: String, size: IntRange): List<JsonElement> {
        val list = get(key) as? JsonArray ?: fail(key, "must be a list")
        if (list.size() !in size) fail(key, "must have ${size.first} to ${size.last} entries")
        return list.toList()
    }
    fun texts(key: String, size: IntRange, max: Int = 80): List<String> =
        list(key, size).map { checkText(key, it, max) }.also { if (it.toSet().size != it.size) fail(key, "repeats an entry") }
    fun wholes(key: String, size: IntRange, range: LongRange): List<Long> = list(key, size).map {
        asWhole(key, (it as? JsonPrimitive)?.takeIf { v -> v.isNumber }?.asDouble ?: fail(key, "must contain numbers"), range)
    }
    fun part(key: String): Part = Part(get(key) as? JsonObject ?: fail(key, "must be an object"), at(key))
    fun <T> parts(key: String, size: IntRange, read: (Part) -> T): List<T> = list(key, size).mapIndexed { i, value ->
        val part = Part(value as? JsonObject ?: fail("$key[${i+1}]", "must be an object"), at("$key[${i+1}]"))
        read(part).also { part.finish() }
    }
    fun names(key: String, size: IntRange, range: LongRange): Map<Long, String> {
        val table = get(key) as? JsonObject ?: fail(key, "must be an object")
        if (table.size() !in size) fail(key, "must have ${size.first} to ${size.last} entries")
        return table.keySet().associate { name ->
            val n = name.toLongOrNull()?.takeIf { it.toString() == name && it in range }
                ?: fail(key, "'${name.take(20)}' must be a whole number from ${range.first} to ${range.last}")
            n to checkText(key, table.get(name), 48, true)
        }
    }
}

package com.avirup.elmobd.vehicles

import kotlinx.serialization.json.Json

private const val MAX_BYTES = 256 * 1024
private val vin = Regex("(?<![A-Za-z0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)

private const val PRIVATE_DATA = "The file seems to hold a VIN"

private fun hasPrivateData(text: String) = vin.findAll(text).any { match -> match.value.any(Char::isDigit) }

internal fun safeMessage(text: String) = if (hasPrivateData(text)) PRIVATE_DATA else text

// Check strings before deserialization. JSON objects otherwise silently keep the last duplicate,
// and a decoding error can include the offending text. Leave syntax and types to the JSON decoder.
internal fun checkVehicleJson(text: String) {
    require(text.length <= MAX_BYTES && text.encodeToByteArray().size <= MAX_BYTES) { "The file is too large" }
    val objects = ArrayDeque<MutableSet<String>>()
    var i = 0
    while (i < text.length) {
        when (text[i++]) {
            '{' -> objects.addLast(mutableSetOf())
            '}' -> require(objects.removeLastOrNull() != null) { "Unexpected end of object" }
            '"' -> {
                val start = i
                var escaped = false
                while (i < text.length && text[i] != '"') {
                    if (text[i++] == '\\') {
                        escaped = true
                        i++
                    }
                }
                require(i < text.length) { "Unterminated JSON string" }
                val value = if (escaped) Json.decodeFromString<String>(text.substring(start - 1, i + 1))
                    else text.substring(start, i)
                require(!hasPrivateData(value)) { PRIVATE_DATA }
                i++
                while (i < text.length && text[i].isWhitespace()) i++
                if (text.getOrNull(i) == ':') {
                    require(objects.lastOrNull()?.add(value) == true) { "Repeated JSON key $value at position $start" }
                    // State keys become Longs. Reject aliases such as "01" that would overwrite "1".
                    val code = value.toLongOrNull()
                    require(code == null || code.toString() == value) {
                        "Invalid state code at position $start"
                    }
                }
            }
        }
    }
}

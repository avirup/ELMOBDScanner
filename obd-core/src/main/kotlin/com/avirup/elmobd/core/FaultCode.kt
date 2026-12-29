package com.avirup.elmobd.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Stored codes are confirmed. Pending ones were seen in the current or last drive. Permanent ones stay until the
// car has checked the repair itself, and many cars do not have them.
enum class FaultKind(val service: Int) { Stored(0x03), Pending(0x07), Permanent(0x0A) }

@Serializable
private class FaultCodeFile(val format: Int, val source: String, val codes: Map<String, String>)

// Fault codes such as P0301. Only the words come from a data file.
object FaultCode {
    private val pattern = Regex("[PCBU][0-3][0-9A-F]{3}")

    // First use reads the bundled file. Load it away from the UI thread.
    private val texts: Map<String, String> by lazy {
        val stream = checkNotNull(FaultCode::class.java.getResourceAsStream("/fault-codes.json"))
        val file = Json.decodeFromString<FaultCodeFile>(stream.use { it.readBytes().decodeToString() })
        require(file.format == 1 && file.source.isNotBlank()) { "Unknown fault code file" }
        for ((code, text) in file.codes) require(isCode(code) && !isMakersOwn(code) && text.isNotBlank()) { "$code is not a standard code" }
        file.codes
    }

    fun isCode(text: String) = pattern.matches(text)

    // Two bytes for each code. Zeros only fill up a message.
    fun list(bytes: List<Int>): List<String> {
        require(bytes.size % 2 == 0)
        bytes.requireBytes()
        return bytes.chunked(2).filter { (high, low) -> high != 0 || low != 0 }.map { (high, low) ->
            "PCBU"[high shr 6].toString() + (high shr 4 and 3) + "%03X".format((high and 15) * 256 + low)
        }.distinct()
    }

    // Each maker gives these its own meaning, so no general description can be right.
    fun isMakersOwn(code: String): Boolean {
        val group = code[1]
        return group == '1' || (group == '2' && code[0] != 'P') || (code[0] == 'P' && group == '3' && code[2] < '4')
    }

    // Null when the app has no description. It never guesses one.
    fun description(code: String): String? = texts[code]
}

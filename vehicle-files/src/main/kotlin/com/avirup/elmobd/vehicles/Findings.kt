package com.avirup.elmobd.vehicles

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

// Where a value sits, in the words of a vehicle file. Bit 0 is the highest bit of the first byte.
@Serializable
data class ValuePlace(val ecu: String, @SerialName("request") val wire: String, val bit: Int, val width: Int, val littleEndian: Boolean = false) {
    val byte get() = bit / 8
    val block get() = "$ecu/$wire"
}

// Who proposed a meaning. It decides where its score starts.
@Serializable
enum class Origin { @SerialName("llm") Llm, @SerialName("file") File, @SerialName("maker") Maker }

@Serializable
enum class Outcome {
    @SerialName("passed") Passed, @SerialName("mixed") Mixed, @SerialName("failed") Failed,
    // It also passed with shifted step times.
    @SerialName("coincidence") Coincidence,
    // Too few replies, or the condition was lost.
    @SerialName("unclear") Unclear
}

// One check in one session. "order" describes the order of the steps, because the same order twice proves less.
// "rivals" are other values that did the same, and "readings" known ones. "open" says that the pass cannot tell the meaning
// from a simpler explanation, so it never becomes Likely by it.
@Serializable
data class CheckResult(val test: String, val session: String, val at: Long, val order: String, val check: CheckKind, val outcome: Outcome,
                       val clean: Int, val rounds: Int, val rivals: List<ValuePlace> = emptyList(), val readings: List<String> = emptyList(),
                       val open: Boolean = false, val error: Double? = null, val note: String? = null)

@Serializable
data class Meaning(
    val id: String, val name: String, val probability: Int = 0, val why: String = "", val origin: Origin = Origin.Llm,
    val factor: Double? = null, val offset: Double? = null, val unit: String? = null, val states: Map<String, String> = emptyMap(),
    // Contradicted by a recording from before the test. That can only rule out.
    val contradicted: Boolean = false, val promoted: Boolean = false, val results: List<CheckResult> = emptyList()
)

@Serializable
data class FoundValue(val place: ValuePlace, val meanings: List<Meaning>)

// What an export contained. A reply may only speak about these blocks. The number is their length in bytes.
@Serializable
data class ExportMark(val id: String, val at: Long, val blocks: Map<String, Int>)

// One run of the experiment with its own findings, so nothing of it mixes with the real ones. "decoys" names invented
// blocks and the real one each is made from.
@Serializable
data class HiddenRun(val id: String, val at: Long, val llm: String, val decoys: Map<String, String>, val found: Findings,
                     val rounds: Int = 0, val driverMs: Long = 0, val ended: Boolean = false)

@Serializable
data class Findings(val car: String, val values: List<FoundValue> = emptyList(), val tests: List<GuidedTest> = emptyList(),
                    val exports: List<ExportMark> = emptyList(), val own: List<ActionItem> = emptyList(),
                    // Recordings of tests that were already judged.
                    val judged: List<String> = emptyList(),
                    // Runs of the hidden readings experiment, the newest first.
                    val hidden: List<HiddenRun> = emptyList()) {
    fun meaning(id: String): Pair<FoundValue, Meaning>? =
        values.firstNotNullOfOrNull { value -> value.meanings.find { it.id == id }?.let { value to it } }

    fun change(id: String, edit: (Meaning) -> Meaning) = copy(values = values.map { value ->
        if (value.meanings.none { it.id == id }) value else value.copy(meanings = value.meanings.map { if (it.id == id) edit(it) else it })
    })

    fun exported(mark: ExportMark) = copy(exports = (listOf(mark) + exports.filter { it.id != mark.id }).take(EXPORTS))

    private companion object { const val EXPORTS = 10 }
}

// Unreadable findings are set aside, and those of a newer app are left alone.
class FindingsError(message: String) : IOException(message)

// One file for each car, beside the car's own record. CarStore deletes it with the car. It needs one owner, like CarStore.
class FindingsStore(private val folder: File) {
    @Serializable private class FileJson(val format: Int, val findings: Findings)

    fun load(car: String): Findings {
        val file = file(folder, car)
        if (!file.isFile) return Findings(car)
        if (file.length() > MAX_SAVED_BYTES) throw FindingsError("The findings are too large")
        val text = file.readText()
        try {
            val root = Json.parseToJsonElement(text).jsonObject
            val format = (root["format"] as? JsonPrimitive)?.intOrNull ?: throw SerializationException("No format")
            if (format > FORMAT) throw FindingsError("Made by a newer version of the app")
            val found = Json.decodeFromJsonElement<FileJson>(root).findings
            require(found.car == car)
            return found
        } catch (_: IllegalArgumentException) {
            file.setAside()
            throw FindingsError("The findings were damaged and set aside")
        }
    }

    fun save(findings: Findings) = file(folder, findings.car).replaceSafely(Json.encodeToString(FileJson(FORMAT, findings)))

    internal companion object {
        private const val FORMAT = 1
        private val plain = Regex("[A-Za-z0-9-]{1,64}")
        fun file(folder: File, car: String): File {
            require(plain.matches(car)) { "Not a record id" }
            return File(folder, "findings-$car.json")
        }
        fun delete(folder: File, car: String) { Files.deleteIfExists(file(folder, car).toPath()) }
    }
}

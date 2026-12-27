package com.avirup.elmobd.core

import kotlinx.serialization.Serializable

// Labels are only for showing. No code may depend on their wording.
sealed interface MeasuredValue {
    data class Number(val value: Double) : MeasuredValue
    // The label is null when the car sends a code without an agreed meaning. The code can still be shown.
    data class Code(val code: Long, val label: String?) : MeasuredValue
    data class Flags(val set: List<String>) : MeasuredValue
    // The ECU itself says that it has nothing to report. This is not zero.
    data object NotAvailable : MeasuredValue
}

private val idPattern = Regex("[a-z]+\\.[a-zA-Z0-9]+")

// Where one value sits in the data bytes, and how to turn it into something readable. It is plain data, so
// vehicle files can later describe their own values the same way. Bit 0 is the highest bit of the first byte.
// It has either a unit, a list of states, or one flag name for each bit.
@Serializable
class Measurement(
    val id: String, val name: String, val bit: Int = 0, val width: Int,
    val unit: String? = null, val factor: Double = 1.0, val divisor: Double = 1.0, val offset: Double = 0.0,
    val states: Map<Long, String> = emptyMap(), val flags: List<String> = emptyList(),
    val missing: Set<Long> = emptySet()
) {
    init {
        require(idPattern.matches(id)) { "\"$id\" is not a valid id" }
        require(name.isNotBlank()) { "$id has no name" }
        require(bit >= 0 && width in 1..32) { "$id has an impossible position" }
        require(listOf(unit != null, states.isNotEmpty(), flags.isNotEmpty()).count { it } == 1) {
            "$id needs exactly one of unit, states and flags"
        }
        require(unit == null || unit.isNotBlank()) { "$id has a blank unit" }
        require(unit != null || (factor == 1.0 && divisor == 1.0 && offset == 0.0)) { "$id has scaling but no unit" }
        require(factor != 0.0 && divisor != 0.0 && listOf(factor, divisor, offset).all { it.isFinite() }) {
            "$id has impossible scaling"
        }
        require(flags.isEmpty() || flags.size == width) { "$id needs one flag name for each bit" }
        require((states.values + flags).all { it.isNotBlank() }) { "$id has a blank label" }
        val highest = (1L shl width) - 1
        require((states.keys + missing).all { it in 0..highest }) { "$id lists a code that does not fit" }
    }

    fun value(bytes: List<Int>): MeasuredValue {
        require(bit + width <= bytes.size * 8) { "$id needs more bytes" }
        var raw = 0L
        for (i in bit until bit + width) raw = (raw shl 1) or ((bytes[i / 8] shr (7 - i % 8)) and 1).toLong()
        return when {
            raw in missing -> MeasuredValue.NotAvailable
            unit != null -> MeasuredValue.Number(raw * factor / divisor + offset)
            flags.isNotEmpty() -> MeasuredValue.Flags(flags.filterIndexed { i, _ -> (raw shr (width - 1 - i)) and 1L == 1L })
            else -> MeasuredValue.Code(raw, states[raw])
        }
    }
}

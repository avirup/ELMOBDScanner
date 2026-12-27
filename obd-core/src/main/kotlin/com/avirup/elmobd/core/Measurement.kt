package com.avirup.elmobd.core

// Labels are only for showing. No code may depend on their wording.
sealed interface MeasuredValue {
    data class Number(val value: Double) : MeasuredValue
    // The label is null when the car sends a code without an agreed meaning. The code can still be shown.
    data class Code(val code: Long, val label: String?) : MeasuredValue
    class Flags internal constructor(val mask: Long, labels: List<String>) : MeasuredValue {
        val set: List<String> = buildList {
            for ((index, label) in labels.withIndex()) {
                if (mask and (1L shl (labels.lastIndex - index)) != 0L) add(label)
            }
        }
    }
    // The ECU itself says that it has nothing to report. This is not zero.
    data object NotAvailable : MeasuredValue
}

private val idPattern = Regex("[a-z]+\\.[a-zA-Z0-9]+")

// Where one value sits in the data bytes, and how to turn it into something readable. It is plain data, so
// vehicle files can later describe their own values the same way. Bit 0 is the highest bit of the first byte.
// It has either a unit, a list of states, or one flag name for each bit.
class Measurement(
    val id: String, val name: String, val bit: Int = 0, val width: Int,
    val unit: String? = null, val factor: Double = 1.0, val divisor: Double = 1.0, val offset: Double = 0.0,
    states: Map<Long, String> = emptyMap(), flags: List<String> = emptyList(),
    missing: Set<Long> = emptySet()
) {
    val states: Map<Long, String> = buildMap { putAll(states) }
    val flags: List<String> = buildList { addAll(flags) }
    val missing: Set<Long> = buildSet { addAll(missing) }

    init {
        require(idPattern.matches(id)) { "\"$id\" is not a valid id" }
        require(name.isNotBlank()) { "$id has no name" }
        require(width in 1..32 && bit in 0..(Int.MAX_VALUE - width)) { "$id has an impossible position" }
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
        require(missing.none { it in states }) { "$id marks a known state as missing" }
        // A linear formula reaches its extremes at the endpoints.
        require(scale(0).isFinite() && scale(highest).isFinite()) { "$id overflows its numeric range" }
    }

    private fun scale(raw: Long) = raw * factor / divisor + offset

    internal fun requireFits(size: Int) {
        require(bit + width <= size * 8L) { "$id does not fit in $size bytes" }
    }

    fun value(bytes: List<Int>): MeasuredValue {
        validateBytes(bytes)
        return extract(bytes)
    }

    private fun extract(bytes: List<Int>): MeasuredValue {
        requireFits(bytes.size)
        var raw = 0L
        for (i in bit until bit + width) raw = (raw shl 1) or ((bytes[i / 8] shr (7 - i % 8)) and 1).toLong()
        return when {
            raw in missing -> MeasuredValue.NotAvailable
            unit != null -> MeasuredValue.Number(scale(raw))
            flags.isNotEmpty() -> MeasuredValue.Flags(raw, flags)
            else -> MeasuredValue.Code(raw, states[raw])
        }
    }

    // Check a shared payload once, even when a PID supplies several fields.
    internal companion object {
        private fun validateBytes(data: List<Int>) {
            require(data.all { it in 0..255 }) { "Measurement data must contain only bytes" }
        }

        fun convert(fields: List<Measurement>, data: List<Int>): Map<String, MeasuredValue> {
            validateBytes(data)
            return buildMap {
                for (field in fields) put(field.id, field.extract(data))
            }
        }
    }
}

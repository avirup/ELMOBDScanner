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

internal const val FIRST_BIT = 0
internal const val IDENTITY_SCALE = 1.0
internal const val NO_OFFSET = 0.0

private val idPattern = Regex("[a-z]+\\.[a-zA-Z0-9]+")

// Where one value sits in the data bytes, and how to turn it into something readable. Standard readings and
// vehicle files describe their values the same way. Bit 0 is the highest bit of the first byte.
// It has either a unit, a list of states, or one flag name for each bit.
class Measurement(
    val id: String, val name: String, val bit: Int = FIRST_BIT, val width: Int,
    val unit: String? = null, val factor: Double = IDENTITY_SCALE,
    val divisor: Double = IDENTITY_SCALE, val offset: Double = NO_OFFSET,
    states: Map<Long, String> = emptyMap(), flags: List<String> = emptyList(),
    missing: Set<Long> = emptySet(),
    // The lowest byte comes first. Standard readings never do this, but some manufacturers do.
    val littleEndian: Boolean = false,
    // Two's complement. "missing" still lists the raw codes.
    val signed: Boolean = false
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
        require(unit != null || (factor == IDENTITY_SCALE && divisor == IDENTITY_SCALE && offset == NO_OFFSET)) { "$id has scaling but no unit" }
        require(factor != 0.0 && divisor != 0.0 && listOf(factor, divisor, offset).all { it.isFinite() }) {
            "$id has impossible scaling"
        }
        require(flags.isEmpty() || flags.size == width) { "$id needs one flag name for each bit" }
        require((states.values + flags).all { it.isNotBlank() }) { "$id has a blank label" }
        val highest = (1L shl width) - 1
        require((states.keys + missing).all { it in 0..highest }) { "$id lists a code that does not fit" }
        require(missing.none { it in states }) { "$id marks a known state as missing" }
        require(!littleEndian || (bit % 8 == 0 && width % 8 == 0 && width > 8)) { "$id needs two or more whole bytes to reverse them" }
        require(!signed || (unit != null && width > 1)) { "$id is signed but is not a number" }
        // A linear formula reaches its extremes at the endpoints.
        val lowest = if (signed) -(1L shl (width - 1)) else 0
        require(scale(lowest).isFinite() && scale(lowest + highest).isFinite()) { "$id overflows its numeric range" }
    }

    private fun scale(raw: Long) = raw * factor / divisor + offset

    private fun requireFits(size: Int) {
        require(bit + width <= size * 8L) { "$id does not fit in $size bytes" }
    }

    fun value(bytes: List<Int>): MeasuredValue {
        requireFits(bytes.size)
        bytes.requireBytes()
        return extract(bytes)
    }

    private fun extract(bytes: List<Int>): MeasuredValue {
        val raw = if (littleEndian) bytes.subList(bit / 8, (bit + width) / 8).asReversed().unsignedBits(0, width)
                  else bytes.unsignedBits(bit, width)
        return when {
            raw in missing -> MeasuredValue.NotAvailable
            unit != null -> MeasuredValue.Number(scale(if (signed && raw shr (width - 1) == 1L) raw - (1L shl width) else raw))
            flags.isNotEmpty() -> MeasuredValue.Flags(raw, flags)
            else -> MeasuredValue.Code(raw, states[raw])
        }
    }

    // Shared by the layouts of one ECU or one catalogue.
    class FieldIds {
        private val seen = mutableSetOf<String>()
        internal fun add(id: String) {
            require(seen.add(id)) { "$id is listed twice" }
        }
    }

    // Bind checked fields to their exact payload length once when loading a file.
    class Layout(val bytes: Int, ids: FieldIds = FieldIds(), define: MutableList<Measurement>.() -> Unit) {
        val fields: List<Measurement> = buildList(define)
        init {
            require(bytes > 0 && fields.isNotEmpty()) { "A layout needs data bytes and values" }
            for (field in fields) {
                field.requireFits(bytes)
                ids.add(field.id)
            }
        }

        fun values(data: List<Int>): Map<String, MeasuredValue> {
            require(data.size == bytes) { "Expected $bytes data bytes" }
            data.requireBytes()
            return buildMap {
                for (field in fields) put(field.id, field.extract(data))
            }
        }
    }
}

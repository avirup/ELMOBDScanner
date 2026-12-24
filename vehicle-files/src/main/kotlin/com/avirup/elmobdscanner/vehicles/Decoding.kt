package com.avirup.elmobdscanner.vehicles

enum class ReplyState { Good, Blank, WrongLength }

// Missing, out of range and unlisted stay separate, and none of them turns into zero or Off.
enum class ValueState { Good, Missing, OutOfRange, UnknownCode, NotApplicable }

data class FieldValue(val field: VehicleField, val item: Int?, val state: ValueState, val number: Double?, val text: String) {
    val label get() = field.label + (item?.let { " $it" } ?: "")
}

data class DecodedReply(val state: ReplyState, val values: List<FieldValue>)

// The payload starts after the echoed service and identifier. Bit 0 is the top bit of byte 0.
fun VehicleFile.decode(request: ReadRequest, payload: IntArray): DecodedReply {
    require(payload.all { it in 0..255 })
    if (request.length != null && payload.size != request.length) return DecodedReply(ReplyState.WrongLength, emptyList())
    if (payload.isNotEmpty() && payload.first() in request.blank && payload.all { it == payload.first() })
        return DecodedReply(ReplyState.Blank, emptyList())
    return DecodedReply(ReplyState.Good, fields(request).flatMap { f ->
        val applies = f.condition?.let { payload.bits(it.bit, it.width) == it.equals } ?: true
        (0 until f.count).map { i ->
            val item = if (f.count > 1) i + 1 else null
            if (applies) f.value(payload, f.bit + i * f.stepBits, item)
            else FieldValue(f, item, ValueState.NotApplicable, null, "")
        }
    })
}

private fun IntArray.bits(start: Int, width: Int): Long {
    var n = 0L
    for (i in start until start + width) n = n * 2 + ((this[i / 8] shr (7 - i % 8)) and 1)
    return n
}

private fun VehicleField.value(payload: IntArray, at: Int, item: Int?): FieldValue {
    if (type == FieldType.Text) {
        val bytes = payload.slice(at / 8 until (at + width) / 8).dropLastWhile { it == 0 || it == 255 }
        val text = bytes.map { it.toChar() }.joinToString("").trim()
        return if (text.isEmpty()) FieldValue(this, item, ValueState.Missing, null, "")
            else if (bytes.any { it !in 32..126 }) FieldValue(this, item, ValueState.UnknownCode, null, "Not readable as text")
            else FieldValue(this, item, ValueState.Good, null, text)
    }
    val raw = if (little) (width / 8 - 1 downTo 0).fold(0L) { n, i -> n * 256 + payload[at / 8 + i] }
        else payload.bits(at, width)
    if (raw in missing) return FieldValue(this, item, ValueState.Missing, null, "")
    return when (type) {
        FieldType.Status -> names[raw]?.let { FieldValue(this, item, ValueState.Good, null, it) }
            ?: FieldValue(this, item, ValueState.UnknownCode, null, "Unknown ($raw)")
        FieldType.Flags -> {
            val on = names.filterKeys { raw shr it.toInt() and 1L == 1L }.values
            FieldValue(this, item, ValueState.Good, null, on.joinToString().ifEmpty { "None" })
        }
        else -> {
            val n = if (signed && raw >= 1L shl (width - 1)) raw - (1L shl width) else raw
            val v = n * factor / divisor + offset
            FieldValue(this, item, if (v in min..max) ValueState.Good else ValueState.OutOfRange, v, "")
        }
    }
}

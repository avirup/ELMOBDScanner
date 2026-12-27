package com.avirup.elmobd.core

import kotlinx.serialization.Serializable

// One value as it is written in a data file, for standard readings and vehicle files alike.
// Shared state tables are resolved once at load time.
@Serializable
class MeasurementField(
    val id: String, val name: String, val bit: Int = FIRST_BIT, val width: Int,
    val unit: String? = null, val factor: Double = IDENTITY_SCALE,
    val divisor: Double = IDENTITY_SCALE, val offset: Double = NO_OFFSET,
    val states: Map<Long, String> = emptyMap(), val stateTable: String? = null,
    val flags: List<String> = emptyList(), val missing: List<Long> = emptyList(),
    val littleEndian: Boolean = false, val signed: Boolean = false,
    // Only in vehicle files. Whether the value was compared with a known one on a real car.
    val confirmed: Boolean? = null
) {
    fun resolve(tables: Map<String, Map<Long, String>>): Measurement {
        val codes = if (stateTable == null) states else {
            require(stateTable.isNotBlank()) { "$id has a blank state table name" }
            require(states.isEmpty()) { "$id declares states twice" }
            requireNotNull(tables[stateTable]?.takeIf { it.isNotEmpty() }) { "$id refers to unknown table $stateTable" }
        }
        val unavailable = missing.toSet()
        require(unavailable.size == missing.size) { "$id repeats a missing code" }
        return Measurement(id = id, name = name, bit = bit, width = width, unit = unit,
            factor = factor, divisor = divisor, offset = offset, states = codes, flags = flags, missing = unavailable,
            littleEndian = littleEndian, signed = signed)
    }
}

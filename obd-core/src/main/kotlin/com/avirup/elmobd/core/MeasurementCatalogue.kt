package com.avirup.elmobd.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Keep file references out of the converter. Resolve shared state tables once at load time.
@Serializable
private class Field(
    val id: String, val name: String, val bit: Int = FIRST_BIT, val width: Int,
    val unit: String? = null, val factor: Double = IDENTITY_SCALE,
    val divisor: Double = IDENTITY_SCALE, val offset: Double = NO_OFFSET,
    val states: Map<Long, String> = emptyMap(), val stateTable: String? = null,
    val flags: List<String> = emptyList(), val missing: List<Long> = emptyList()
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
            factor = factor, divisor = divisor, offset = offset, states = codes, flags = flags, missing = unavailable)
    }
}

@Serializable
private data class PidMeasurements(val pid: String, val bytes: Int, val values: List<Field>)

@Serializable
private class MeasurementFile(
    val format: Int, val source: String, val measurements: List<PidMeasurements>,
    val stateTables: Map<String, Map<Long, String>> = emptyMap()
)

class MeasurementCatalogue private constructor(file: MeasurementFile) {
    private val byPid: Map<Int, Measurement.Layout>
    private val byId: Map<String, Measurement>
    val pids: Set<Int> get() = byPid.keys

    init {
        require(file.format == FORMAT) { "Format ${file.format} is not known" }
        require(file.source.isNotBlank()) { "Missing measurement source" }
        require(file.measurements.isNotEmpty()) { "Empty measurement catalogue" }
        val ids = mutableMapOf<String, Measurement>()
        val unused = file.stateTables.keys.toMutableSet()
        byPid = buildMap {
            for ((pid, bytes, values) in file.measurements) {
                require(pidPattern.matches(pid)) { "$pid is not a PID" }
                val number = pid.toInt(16)
                require(number !in this) { "PID $pid is listed twice" }
                require(SupportBitmap.isReading(number)) { "PID $pid is a support page" }
                require(bytes in 1..MAX_PID_BYTES && values.isNotEmpty()) { "PID $pid has invalid length or no values" }
                put(number, Measurement.Layout(bytes) {
                    for (field in values) {
                        field.stateTable?.let { unused.remove(it) }
                        val value = field.resolve(file.stateTables)
                        require(ids.put(value.id, value) == null) { "${value.id} is listed twice" }
                        add(value)
                    }
                })
            }
        }
        require(unused.isEmpty()) { "Unused state tables: $unused" }
        byId = ids
    }

    operator fun get(id: String): Measurement = byId.getValue(id)

    fun widths(pids: Collection<Int>): Map<Int, Int> = buildMap {
        for (pid in pids) put(pid, byPid.getValue(pid).bytes)
    }

    fun values(pid: Int, data: List<Int>): Map<String, MeasuredValue> = byPid.getValue(pid).values(data)

    companion object {
        // Format 1 bounds the data for one PID. Each protocol also limits the entire reply.
        private const val MAX_PID_BYTES = 255
        private const val FORMAT = 1
        private val pidPattern = Regex("[0-9A-F]{2}")

        // First use reads the bundled file. Load it away from the UI thread.
        val standard: MeasurementCatalogue by lazy {
            val file = checkNotNull(MeasurementCatalogue::class.java.getResourceAsStream("/standard-measurements.json"))
            read(file.use { it.readBytes().decodeToString() })
        }

        internal fun read(json: String) = MeasurementCatalogue(Json.decodeFromString<MeasurementFile>(json))
    }
}

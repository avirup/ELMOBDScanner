package com.avirup.elmobd.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Keep file references out of the converter. Resolve shared state tables once at load time.
@Serializable
private class Field(
    val id: String, val name: String, val bit: Int = 0, val width: Int,
    val unit: String? = null, val factor: Double = 1.0, val divisor: Double = 1.0, val offset: Double = 0.0,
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
        return Measurement(id, name, bit, width, unit, factor, divisor, offset, codes, flags, unavailable)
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
    private class Entry(val bytes: Int, val fields: List<Measurement>)

    private val byPid: Map<Int, Entry>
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
                require(!SupportBitmap.isPage(number)) { "PID $pid is a support page" }
                require(bytes in 1..255 && values.isNotEmpty()) { "PID $pid has invalid length or no values" }
                val fields = buildList<Measurement> {
                    for (field in values) {
                        field.stateTable?.let { unused.remove(it) }
                        val value = field.resolve(file.stateTables)
                        value.requireFits(bytes)
                        require(ids.put(value.id, value) == null) { "${value.id} is listed twice" }
                        add(value)
                    }
                }
                put(number, Entry(bytes, fields))
            }
        }
        require(unused.isEmpty()) { "Unused state tables: $unused" }
        byId = buildMap { putAll(ids) }
    }

    operator fun get(id: String): Measurement = byId.getValue(id)

    fun widths(pids: Collection<Int>): Map<Int, Int> = buildMap {
        for (pid in pids) put(pid, byPid.getValue(pid).bytes)
    }

    fun values(pid: Int, data: List<Int>): Map<String, MeasuredValue> {
        val entry = byPid.getValue(pid)
        require(data.size == entry.bytes) { "PID %02X needs %d bytes".format(pid, entry.bytes) }
        return Measurement.convert(entry.fields, data)
    }

    companion object {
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

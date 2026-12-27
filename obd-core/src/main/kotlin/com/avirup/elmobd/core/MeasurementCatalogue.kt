package com.avirup.elmobd.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class PidMeasurements(val pid: String, val bytes: Int, val values: List<MeasurementField>)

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
                val number = parsePid(pid)
                require(number !in this) { "PID $pid is listed twice" }
                require(SupportBitmap.isReading(number)) { "PID $pid is a support page" }
                require(bytes in 1..MAX_PID_BYTES) { "PID $pid has invalid length" }
                put(number, Measurement.Layout(bytes) {
                    for (field in values) {
                        field.stateTable?.let { unused.remove(it) }
                        require(field.confirmed == null) { "${field.id}: \"confirmed\" belongs in vehicle files" }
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
    fun find(id: String): Measurement? = byId[id]

    fun pid(text: String): Int = parsePid(text).also {
        require(it in pids) { "$text is not in the standard catalogue" }
    }

    // The values of one PID, or null when the app has no formula for it.
    fun layout(pid: Int): Measurement.Layout? = byPid[pid]

    fun widths(pids: Collection<Int>): Map<Int, Int> = buildMap {
        for (pid in pids) put(pid, byPid.getValue(pid).bytes)
    }

    fun values(pid: Int, data: List<Int>): Map<String, MeasuredValue> = byPid.getValue(pid).values(data)

    companion object {
        // Format 1 bounds the data for one PID. Each protocol also limits the entire reply.
        private const val MAX_PID_BYTES = 255
        private const val FORMAT = 1
        private val pidPattern = Regex("[0-9A-F]{2}")

        private fun parsePid(text: String): Int {
            require(pidPattern.matches(text)) { "$text is not a PID" }
            return text.toInt(16)
        }

        // First use reads the bundled file. Load it away from the UI thread.
        val standard: MeasurementCatalogue by lazy {
            val file = checkNotNull(MeasurementCatalogue::class.java.getResourceAsStream("/standard-measurements.json"))
            read(file.use { it.readBytes().decodeToString() })
        }

        internal fun read(json: String) = MeasurementCatalogue(Json.decodeFromString<MeasurementFile>(json))
    }
}

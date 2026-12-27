package com.avirup.elmobd.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The values in the reply to one PID, which is written in hex as in the standard.
@Serializable
class PidMeasurements(val pid: String, val bytes: Int, val values: List<Measurement>) {
    init {
        require(Regex("[0-9A-F]{2}").matches(pid)) { "\"$pid\" is not a PID" }
        require(!SupportBitmap.isPage(number)) { "PID $pid is a list of supported readings" }
        require(bytes in 1..255) { "PID $pid has an impossible length" }
        require(values.isNotEmpty()) { "PID $pid has no values" }
        for (value in values) require(value.bit + value.width <= bytes * 8) { "${value.id} does not fit in PID $pid" }
    }

    val number: Int get() = pid.toInt(16)
}

@Serializable
private class MeasurementFile(val format: Int, val source: String, val measurements: List<PidMeasurements>)

// The standard readings that this app can turn into values.
class MeasurementCatalogue private constructor(entries: List<PidMeasurements>) {
    private val byPid = entries.associateBy { it.number }
    val pids: Set<Int> get() = byPid.keys

    // The length of each reply, as ObdDecoder.readings needs it.
    fun widths(pids: Collection<Int>): Map<Int, Int> = pids.associateWith { byPid.getValue(it).bytes }

    // "data" is what ObdDecoder.readings gives for this PID.
    fun values(pid: Int, data: List<Int>): Map<Measurement, MeasuredValue> {
        val entry = byPid.getValue(pid)
        require(data.size == entry.bytes) { "PID ${entry.pid} needs ${entry.bytes} bytes" }
        return entry.values.associateWith { it.value(data) }
    }

    companion object {
        private const val FORMAT = 1

        // The file is part of the app and changes only with an app update. The first use reads it, so do
        // that away from the screen's thread.
        val standard: MeasurementCatalogue by lazy {
            val file = checkNotNull(MeasurementCatalogue::class.java.getResourceAsStream("/standard-measurements.json"))
            read(file.use { it.readBytes().decodeToString() })
        }

        // Anything unknown, repeated or impossible is an error that names the entry. Nothing is skipped.
        internal fun read(json: String): MeasurementCatalogue {
            val file = Json.decodeFromString<MeasurementFile>(json)
            require(file.format == FORMAT) { "Format ${file.format} is not known" }
            requireUnique(file.measurements.map { it.pid })
            requireUnique(file.measurements.flatMap { it.values }.map { it.id })
            return MeasurementCatalogue(file.measurements)
        }

        private fun requireUnique(names: List<String>) {
            val seen = mutableSetOf<String>()
            for (name in names) require(seen.add(name)) { "$name is listed twice" }
        }
    }
}

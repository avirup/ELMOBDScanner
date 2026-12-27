package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.ManufacturerReads
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.MeasurementField
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.SupportBitmap
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The message names the entry, so that the author can find it.
class VehicleFileError(message: String) : IllegalArgumentException(message)

@Serializable
private class FileJson(
    val format: Int, val id: String, val version: Int, val name: String, val source: String, val licence: String,
    val covers: CoverJson? = null, val vehicle: VehicleDetails? = null,
    val protocol: String? = null, val ecus: List<EcuJson> = emptyList()
)

@Serializable
private class CoverJson(val make: String, val model: String, val years: List<Int> = emptyList(), val engine: String? = null)

@Serializable
private class EcuJson(
    val address: String, val name: String? = null, val calibrations: List<String> = emptyList(),
    val supports: List<String> = emptyList(), val reads: List<ReadJson> = emptyList()
)

@Serializable
private class ReadJson(val request: String, val bytes: Int, val values: List<MeasurementField>)

// Reads format 3. One wrong entry refuses the whole file, because the rest could be wrong too.
class VehicleFileReader(private val standard: MeasurementCatalogue = MeasurementCatalogue.standard) {
    fun read(text: String): VehicleFile = try {
        require(text.length <= MAX_LENGTH) { "The file is too large" }
        // First, so that a file of the old app is not refused for some unknown entry.
        val format = Json.parseToJsonElement(text).jsonObject["format"]?.jsonPrimitive?.content
        require(format == "$FORMAT") { "Format $format cannot be read, only format $FORMAT" }
        require(vin.findAll(text).none { found -> found.value.any(Char::isDigit) }) { "The file seems to hold a VIN" }
        check(Json.decodeFromString<FileJson>(text))
    } catch (failure: IllegalArgumentException) {
        // The JSON reader adds hints and a copy of the file on further lines.
        throw VehicleFileError(failure.message.orEmpty().lineSequence().first())
    }

    private fun check(file: FileJson): VehicleFile {
        require(id.matches(file.id)) { "\"${file.id}\" is not a valid id" }
        require(file.version > 0) { "The version must be 1 or more" }
        filled("name", file.name)
        filled("source", file.source)
        filled("licence", file.licence)
        file.vehicle?.run {
            require(engineCc == null || engineCc in 1..20_000) { "engineCc is impossible" }
            require(cylinders == null || cylinders in 1..16) { "cylinders is impossible" }
        }
        val protocol = file.protocol?.let {
            requireNotNull(it.singleOrNull()?.let(Protocol::of)) { "\"$it\" is not a protocol from 1 to 9" }
        }
        require(protocol != null || file.ecus.isEmpty()) { "ECUs need a protocol" }
        unique("ECU", file.ecus.map { it.address })
        return VehicleFile(file.id, file.version, file.name, file.source, file.licence, file.covers?.let(::cover),
            file.vehicle, protocol, buildList { for (e in file.ecus) add(at("ECU ${e.address}") { ecu(protocol!!, e) }) })
    }

    private fun cover(cover: CoverJson): Cover = at("covers") {
        filled("make", cover.make)
        filled("model", cover.model)
        filled("engine", cover.engine)
        val years = cover.years
        require(years.size <= 2 && years.all { it in 1980..2100 } && years == years.sorted()) { "years needs a first and a last year" }
        Cover(cover.make, cover.model, if (years.isEmpty()) null else years.first()..years.last(), cover.engine)
    }

    private fun ecu(protocol: Protocol, ecu: EcuJson): VehicleEcu {
        require(protocol.isEcu(ecu.address)) { "not an ECU address on protocol ${protocol.code}" }
        filled("name", ecu.name)
        ecu.calibrations.forEach { filled("calibration", it) }
        unique("calibration", ecu.calibrations)
        unique("supports", ecu.supports)
        val supports = ecu.supports.map { pid ->
            require(this.pid.matches(pid) && SupportBitmap.isReading(pid.toInt(16))) { "supports: \"$pid\" is not a reading" }
            pid.toInt(16)
        }
        require(protocol.isCan || ecu.reads.isEmpty()) { "manufacturer reads need a CAN protocol" }
        unique("request", ecu.reads.map { it.request })
        unique("value", ecu.reads.flatMap { read -> read.values.map { it.id } })
        return VehicleEcu(ecu.address, ecu.name, ecu.calibrations.toSet(), supports.toSet(),
            ecu.reads.map { at("request ${it.request}") { read(protocol, it) } })
    }

    private fun read(protocol: Protocol, read: ReadJson): VehicleRead {
        val request = ManufacturerReads.parse(read.request)
        // The reply repeats the service and the item before its data.
        require(read.bytes in 1..(protocol.framing.maxMessageBytes - read.request.length / 2)) { "impossible number of bytes" }
        require(read.values.isNotEmpty()) { "no values" }
        val layout = Measurement.Layout(read.bytes) { read.values.mapTo(this) { value(it) } }
        return VehicleRead(request, layout, read.values.filter { it.confirmed == true }.map { it.id }.toSet())
    }

    // A standard ID must keep its meaning, or a screen could show the wrong unit.
    private fun value(field: MeasurementField): Measurement {
        val value = field.resolve(emptyMap())
        requireNotNull(field.confirmed) { "${field.id} does not say whether it is confirmed" }
        val known = standard.find(value.id) ?: return value
        require(known.unit == value.unit) { "${value.id} is a standard reading in ${known.unit ?: "states"}" }
        return value
    }

    private fun filled(what: String, text: String?) = require(text == null || text.isNotBlank()) { "$what is blank" }

    private fun unique(what: String, all: List<String>) {
        val twice = all.groupBy { it }.values.firstOrNull { it.size > 1 } ?: return
        throw IllegalArgumentException("$what ${twice.first()} is listed twice")
    }

    private inline fun <T> at(place: String, block: () -> T): T = try {
        block()
    } catch (failure: IllegalArgumentException) {
        throw IllegalArgumentException("$place: ${failure.message}")
    }

    private val pid = Regex("[0-9A-F]{2}")
    private val id = Regex("[a-z0-9]+([.-][a-z0-9]+)*")
    // Calibration numbers have at most 16 characters.
    private val vin = Regex("\\b[A-HJ-NPR-Z0-9]{17}\\b")

    companion object {
        const val FORMAT = 3
        private const val MAX_LENGTH = 256 * 1024
    }
}

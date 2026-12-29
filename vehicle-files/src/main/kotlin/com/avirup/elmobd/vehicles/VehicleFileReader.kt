package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.IdentityRequests
import com.avirup.elmobd.core.ManufacturerReads
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.MeasurementField
import com.avirup.elmobd.core.Protocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

// The message names the entry, so that the author can find it.
class VehicleFileError(message: String) : IllegalArgumentException(message)

@Serializable
private class FileJson(
    val format: Int, val id: String, val version: Int, val name: String, val source: String, val licence: String,
    val covers: CoverJson? = null, val vehicle: VehicleDetails? = null,
    val protocol: String? = null, val ecus: List<EcuJson> = emptyList(),
    val gauges: Map<String, GaugeLimits> = emptyMap(), val gearing: List<Double> = emptyList(),
    val identity: RetryJson = RetryJson()
)

@Serializable
private class RetryJson(val vin: String = "22F190", val serial: String = "22F18C")

@Serializable
private class CoverJson(val make: String, val model: String, val years: List<Int> = emptyList(), val engine: String? = null)

@Serializable
private class EcuJson(
    val address: String, val name: String? = null, val calibrations: List<String> = emptyList(),
    val supports: List<String> = emptyList(), val reads: List<ReadJson> = emptyList()
)

@Serializable
private class ReadJson(val request: String, val bytes: Int, val values: List<MeasurementField>)

// Format 4 adds gauges and gearing, 5 adds identity retries. One wrong entry refuses the whole file, because the rest could be wrong too.
class VehicleFileReader(private val standard: MeasurementCatalogue = MeasurementCatalogue.standard) {
    fun read(text: String): VehicleFile = try {
        checkVehicleJson(text)
        val root = Json.parseToJsonElement(text).jsonObject
        // A legacy file should fail for its format before its other entries are interpreted.
        val format = (root["format"] as? JsonPrimitive)?.takeUnless { it.isString }?.content
        require(format in FORMATS) { "Format ${format?.toIntOrNull()} cannot be read, only ${FORMATS.joinToString()}" }
        require(format == "5" || "identity" !in root) { "identity needs format 5" }
        check(Json.decodeFromJsonElement<FileJson>(root))
    } catch (failure: IllegalArgumentException) {
        // The JSON reader adds hints and a copy of the file on further lines.
        throw VehicleFileError(safeMessage(failure.message.orEmpty().lineSequence().first()))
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
        val addresses = mutableSetOf<String>()
        val definitions = mutableMapOf<String, Measurement>()
        val ecus = buildList {
            for (e in file.ecus) at("ECU ${e.address}") {
                require(addresses.add(e.address)) { "listed twice" }
                add(ecu(requireNotNull(protocol) { "ECUs need a protocol" }, e, definitions))
            }
        }
        require(file.format > 3 || (file.gauges.isEmpty() && file.gearing.isEmpty())) { "gauges and gearing need format 4" }
        for ((id, limits) in file.gauges) at("gauges $id") {
            require((standard.find(id) ?: definitions[id])?.unit != null) { "not a number that this file or the app knows" }
            require(limits.possible) { "low, redFrom and high must be in this order" }
        }
        require(file.gearing.isEmpty() || isGearing(file.gearing)) { "gearing must fall clearly from gear to gear" }
        return VehicleFile(file.id, file.version, file.name, file.source, file.licence, file.covers?.let(::cover),
            file.vehicle, protocol, ecus, file.gauges, file.gearing, IdentityRequests(file.identity.vin, file.identity.serial))
    }

    private fun cover(cover: CoverJson): Cover = at("covers") {
        filled("make", cover.make)
        filled("model", cover.model)
        filled("engine", cover.engine)
        val years = cover.years
        require(years.size <= 2 && years.all { it in 1980..2100 } && years == years.sorted()) { "years needs a first and a last year" }
        Cover(cover.make, cover.model, if (years.isEmpty()) null else years.first()..years.last(), cover.engine)
    }

    private fun ecu(protocol: Protocol, ecu: EcuJson, definitions: MutableMap<String, Measurement>): VehicleEcu {
        require(protocol.isEcu(ecu.address)) { "not an ECU address on protocol ${protocol.code}" }
        filled("name", ecu.name)
        val calibrations = buildSet {
            for (code in ecu.calibrations) {
                require(code.isNotBlank() && code.length <= 16) { "calibration needs 1 to 16 characters" }
                require(add(code)) { "calibration listed twice" }
            }
        }
        val supports = buildSet {
            for (text in ecu.supports) at("supports") {
                require(add(standard.pid(text))) { "$text is listed twice" }
            }
        }
        val requests = mutableSetOf<String>()
        val ids = Measurement.FieldIds()
        val reads = buildList {
            for (entry in ecu.reads) at("request ${entry.request}") {
                require(requests.add(entry.request)) { "listed twice" }
                val parsed = read(protocol, entry, ids)
                for (field in parsed.layout.fields) {
                    val original = standard.find(field.id)
                    val known = original ?: definitions.getOrPut(field.id) { field }
                    require(known.unit == field.unit && known.states == field.states && known.flags == field.flags) {
                        "${field.id} must keep its unit or codes (${known.unit ?: "states or flags"})"
                    }
                    require(original == null || field.id in parsed.confirmed) {
                        "${field.id} is a standard ID and needs a confirmed alternative"
                    }
                }
                add(parsed)
            }
        }
        return VehicleEcu(ecu.address, ecu.name, calibrations, supports, reads)
    }

    private fun read(protocol: Protocol, read: ReadJson, ids: Measurement.FieldIds): VehicleRead {
        val request = ManufacturerReads.parse(read.request)
        ManufacturerReads.checkLength(protocol, request, read.bytes)
        val layout = Measurement.Layout(read.bytes, ids) { read.values.mapTo(this) { it.resolve(emptyMap()) } }
        val confirmed = buildSet {
            for (field in read.values) {
                if (requireNotNull(field.confirmed) { "${field.id} does not say whether it is confirmed" }) add(field.id)
            }
        }
        return VehicleRead(request, layout, confirmed)
    }

    private fun filled(what: String, text: String?) = require(text == null || text.isNotBlank()) { "$what is blank" }

    private inline fun <T> at(place: String, block: () -> T): T = try {
        block()
    } catch (failure: IllegalArgumentException) {
        throw IllegalArgumentException("$place: ${failure.message}")
    }

    private val id = Regex("[a-z0-9]+(?:[.-][a-z0-9]++)*+")
    companion object {
        private val FORMATS = listOf("3", "4", "5")
    }
}

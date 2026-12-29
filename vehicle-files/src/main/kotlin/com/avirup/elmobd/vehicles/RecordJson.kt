package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.SavedEcu
import com.avirup.elmobd.core.SavedFacts
import com.avirup.elmobd.core.Seen
import com.avirup.elmobd.core.VehicleIdentity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

// The message never holds the content, because that can include a VIN.
internal open class RecordError(message: String) : IllegalArgumentException(message)
internal class NewerRecord : RecordError("Made by a newer version of the app")

// "adapter" is no longer used or written, but earlier files hold it. Without it here they would count as damaged.
@Serializable
private class SeenJson<T>(val value: T, val at: Long, val firmware: String? = null, val elm: String? = null, val adapter: String? = null)

@Serializable
private class SavedEcuJson(val vin: SeenJson<String>? = null, val calibrations: SeenJson<List<String>>? = null,
                           val pages: Map<String, SeenJson<String>> = emptyMap())

@Serializable
private class DecisionJson(val id: String? = null)

@Serializable
private class CarJson(
    val format: Int, val id: String, val vin: String? = null, val confirmedWith: List<String> = emptyList(), val name: String? = null,
    val file: DecisionJson? = null, val noticeShownFor: String? = null, val mainEcu: String? = null,
    val protocol: SeenJson<String>? = null, val ecus: Map<String, SavedEcuJson> = emptyMap(),
    val limits: Map<String, GaugeLimits> = emptyMap(), val rpmTop: Double? = null, val gearing: List<Double> = emptyList(),
    val progress: GearProgress? = null, val garage: Garage = Garage(),
    val engineSerial: EngineSerial? = null
)

@Serializable
private class AdaptersJson(val format: Int, val adapters: List<AdapterJson>)

@Serializable
private class AdapterJson(val address: String, val name: String? = null, val firmware: String? = null, val protocol: String? = null, val lastUsed: Long = 0)

// The text of the saved records. A later format must still read the earlier ones.
internal object RecordJson {
    // Format 6 added the engine ECU serial. Format 7 has a list of service items and one reminder for each car.
    private const val CAR_FORMAT = 7
    private const val ADAPTERS_FORMAT = 1

    fun text(car: CarRecord): String = Json.encodeToString(CarJson(CAR_FORMAT, car.id, car.vin, car.confirmedWith.toList(), car.name,
        car.file?.let { DecisionJson(it.id) }, car.noticeShownFor, car.mainEcu, car.facts.protocol?.json { it.code.toString() },
        car.facts.ecus.mapValues { (_, ecu) ->
            SavedEcuJson(ecu.vin?.json { it }, ecu.calibrations?.json { it.toList() }, buildMap {
                for ((page, bytes) in ecu.pages) put("%02X".format(page), bytes.json { b -> b.joinToString("") { "%02X".format(it) } })
            })
        }, car.tuning.limits, car.tuning.rpmTop, car.tuning.gearing, car.tuning.progress, car.garage, car.engineSerial))

    fun car(text: String): CarRecord = read<CarJson, CarRecord>(text, CAR_FORMAT) { json ->
        require(json.vin == null || VehicleIdentity.isVin(json.vin))
        require(json.limits.values.all { it.possible } && (json.gearing.isEmpty() || isGearing(json.gearing)))
        require(json.rpmTop == null || json.rpmTop in 1_000.0..20_000.0)
        val progress = json.progress?.takeIf { p ->
            p.ecu.isNotBlank() && p.runs.size in 1..GearProgress.MAX_RUNS &&
                p.runs.all { it.ratio.isFinite() && it.ratio > 0 }
        }
        CarRecord(json.id, json.vin, json.confirmedWith.toSet(), json.name, json.file?.let { CarRecord.FileDecision(it.id) },
            json.noticeShownFor, json.mainEcu, SavedFacts(json.protocol?.seen(::protocol), json.ecus.mapValues { (_, ecu) ->
                SavedEcu(ecu.vin?.seen { it }, ecu.calibrations?.seen { it.toSet() }, buildMap {
                    for ((page, bytes) in ecu.pages) put(page.hex().single(), bytes.seen { it.hex() })
                })
            }), Tuning(json.limits, json.rpmTop, json.gearing, progress), json.garage.upgraded(), json.engineSerial)
    }

    fun text(adapters: List<AdapterRecord>): String = Json.encodeToString(AdaptersJson(ADAPTERS_FORMAT, adapters.map {
        AdapterJson(it.address, it.name, it.firmware, it.protocol?.code?.toString(), it.lastUsed)
    }))

    fun adapters(text: String): List<AdapterRecord> = read<AdaptersJson, List<AdapterRecord>>(text, ADAPTERS_FORMAT) { json ->
        json.adapters.map { AdapterRecord(it.address, it.name, it.firmware, it.protocol?.let(::protocol), it.lastUsed) }
    }

    private inline fun <reified J, T> read(text: String, newest: Int, build: (J) -> T): T = try {
        val root = Json.parseToJsonElement(text).jsonObject
        val format = requireNotNull((root["format"] as? JsonPrimitive)?.intOrNull)
        if (format > newest) throw NewerRecord()
        require(format >= 1)
        build(Json.decodeFromJsonElement<J>(root))
    } catch (failure: RecordError) {
        throw failure
    } catch (_: IllegalArgumentException) {
        throw RecordError("The record is damaged")
    } catch (_: NoSuchElementException) {
        throw RecordError("The record is damaged")
    }

    private fun protocol(text: String) = requireNotNull(text.singleOrNull()?.let(Protocol::of))
    private fun String.hex(): List<Int> {
        require(length % 2 == 0)
        return chunked(2) { it.toString().toInt(16) }
    }
    private fun <T, J> Seen<T>.json(change: (T) -> J) = SeenJson(change(value), at, firmware?.text, firmware?.elmVersion)
    private fun <J, T> SeenJson<J>.seen(change: (J) -> T) = Seen(change(value), at, firmware?.let { Firmware(it, elm) })
}

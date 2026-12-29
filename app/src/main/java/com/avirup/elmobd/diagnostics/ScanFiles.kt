package com.avirup.elmobd.diagnostics

import com.avirup.elmobd.core.FaultCode
import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.core.MonitorResult
import com.avirup.elmobd.core.Readiness
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.EcuScan
import com.avirup.elmobd.engine.FaultList
import com.avirup.elmobd.engine.ScanEnd
import com.avirup.elmobd.engine.ScanStore
import com.avirup.elmobd.vehicles.MAX_SAVED_BYTES
import com.avirup.elmobd.vehicles.replaceSafely
import com.avirup.elmobd.vehicles.setAside
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

@Serializable
private class ListJson(val codes: List<String>, val complete: Boolean)

// Bytes are written as hexadecimal text. The kinds of code and the end of a scan are saved by name, so never rename them.
@Serializable
private class EcuJson(val ecu: String, val faults: Map<String, ListJson> = emptyMap(), val refused: List<String> = emptyList(),
                      val readiness: String? = null, val freezeCode: String? = null, val freeze: Map<Int, String> = emptyMap(),
                      val monitors: Map<Int, String> = emptyMap(), val calibrations: List<String> = emptyList(),
                      val verification: List<String> = emptyList(), val name: String? = null)

@Serializable
private class ScanJson(val format: Int, val id: String, val at: Long, val car: String?, val name: String,
                       val protocol: String?, val end: String, val ecus: List<EcuJson>)

// One JSON file for each finished scan.
class ScanFiles(private val folder: File) : ScanStore {
    override fun load(): List<DiagnosticScan> {
        if (!folder.exists()) return emptyList()
        val files = folder.listFiles { file -> file.name.endsWith(ENDING) } ?: throw IOException("The folder cannot be read")
        return files.mapNotNull(::read)
    }

    override fun save(scan: DiagnosticScan) = place(scan.id).replaceSafely(Json.encodeToString(write(scan)))

    override fun delete(id: String) {
        val file = place(id)
        if (!file.delete() && file.exists()) throw IOException("The scan cannot be deleted")
    }

    // The name must be a plain id, so it can never point outside the folder.
    private fun place(id: String) = File(folder, UUID.fromString(id).toString() + ENDING)

    private fun read(file: File): DiagnosticScan? = try {
        require(file.length() <= MAX_SAVED_BYTES)
        val root = Json.parseToJsonElement(file.readText()).jsonObject
        val format = requireNotNull((root["format"] as? JsonPrimitive)?.intOrNull)
        // A newer version of the app made it. It stays as it is.
        if (format > FORMAT) null else {
            require(format == FORMAT)
            scan(Json.decodeFromJsonElement<ScanJson>(root)).also { require(place(it.id).name == file.name) }
        }
    } catch (_: IOException) {
        // A read failure is not proof of damage.
        null
    } catch (_: IllegalArgumentException) {
        file.setAside()
        null
    }

    private fun write(scan: DiagnosticScan) = ScanJson(FORMAT, scan.id, scan.at, scan.carId, scan.name, scan.protocol?.toString(),
        requireNotNull(scan.end).name, scan.ecus.map { ecu ->
            EcuJson(ecu.ecu, ecu.faults.entries.associate { (kind, list) -> kind.name to ListJson(list.codes, list.complete) },
                ecu.refused.map { it.name }, ecu.readiness?.let(::hex), ecu.freezeCode, ecu.freeze.mapValues { hex(it.value) },
                ecu.monitors.mapValues { hex(it.value) }, ecu.calibrations.toList(), ecu.verification, ecu.name)
        })

    private fun scan(json: ScanJson) = DiagnosticScan(json.id, json.at, json.car, json.name, json.protocol?.singleOrNull(),
        json.ecus.map(::ecu), ScanEnd.valueOf(json.end))

    private fun ecu(json: EcuJson): EcuScan {
        val codes = json.faults.values.flatMap { it.codes } + listOfNotNull(json.freezeCode)
        require(codes.all(FaultCode::isCode))
        val readiness = json.readiness?.let(::bytes)?.also { Readiness(it) }
        val monitors = json.monitors.mapValues { bytes(it.value) }
        for ((id, data) in monitors) MonitorResult.list(id, data)
        return EcuScan(json.ecu, json.faults.entries.associate { (kind, list) -> FaultKind.valueOf(kind) to FaultList(list.codes, list.complete) },
            json.refused.map { FaultKind.valueOf(it) }.toSet(), readiness, json.freezeCode, json.freeze.mapValues { bytes(it.value) },
            monitors, json.calibrations.toSet(), json.verification, json.name)
    }

    private fun hex(bytes: List<Int>) = bytes.joinToString("") { "%02X".format(it) }

    private fun bytes(text: String): List<Int> {
        require(text.length % 2 == 0)
        return text.chunked(2).map { it.toInt(16) }
    }

    private companion object {
        const val FORMAT = 1
        const val ENDING = ".json"
    }
}

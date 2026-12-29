package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.SavedFacts
import kotlinx.serialization.Serializable

// One steady stretch. "first" marks the first steady ratio after standing still.
@Serializable
data class GearRun(val ratio: Double, val first: Boolean)

@Serializable
data class GearProgress(val ecu: String, val runs: List<GearRun>) {
    fun after(earlier: GearProgress?) = if (earlier?.ecu != ecu) this else GearProgress(ecu, (earlier.runs + runs).takeLast(MAX_RUNS))

    companion object { const val MAX_RUNS = 400 }
}

// One real car, as the app remembers it. The car's own answers win over all of this.
data class CarRecord(
    // Random, so that the file name does not show the VIN.
    val id: String,
    val vin: String? = null,
    // Bluetooth addresses of the adapters with which the driver said "this is my car". Only for a car without a VIN.
    val confirmedWith: Set<String> = emptySet(),
    // The driver's own name for it.
    val name: String? = null,
    // Null as long as the driver has not decided.
    val file: FileDecision? = null,
    // The vehicle file whose automatic selection the driver was told about.
    val noticeShownFor: String? = null,
    val mainEcu: String? = null,
    val facts: SavedFacts = SavedFacts(),
    val tuning: Tuning = Tuning(),
    val garage: Garage = Garage(),
    val engineSerial: EngineSerial? = null
) {
    // A null id means "none of these".
    data class FileDecision(val id: String?)

    // For display. Null when it has never answered.
    val lastSeen: Long? get() = facts.protocol?.at

    // Keep the VIN out of messages.
    override fun toString() = "CarRecord($id)"
}

// How the gauges and the gear fit this one car. What its vehicle file says is not copied here.
data class Tuning(
    // The driver's own limits, by measurement ID. An entry replaces the one of the vehicle file.
    val limits: Map<String, GaugeLimits> = emptyMap(),
    // The top of the general engine speed scale, once the engine turned faster than that.
    val rpmTop: Double? = null,
    // Learned while driving, in the form of VehicleFile.gearing.
    val gearing: List<Double> = emptyList(),
    val progress: GearProgress? = null
) {
    // What is known now wins over what was saved.
    fun over(saved: Tuning) = Tuning(saved.limits + limits, listOfNotNull(rpmTop, saved.rpmTop).maxOrNull(), gearing.ifEmpty { saved.gearing },
        progress ?: saved.progress)
}

// The last protocol is only a hint, because the adapter may sit in another car.
data class AdapterRecord(val address: String, val name: String? = null, val firmware: String? = null,
                         val protocol: Protocol? = null, val lastUsed: Long = 0) {
    override fun toString() = "AdapterRecord"
}

// Only a confirmed association or a serial observed alongside the VIN belongs in the car record.
@Serializable
data class EngineSerial(val value: String, val ecu: String, val at: Long, val firmware: String?) {
    init {
        require(com.avirup.elmobd.core.VehicleIdentity.isSerial(value))
        require(Protocol.entries.any { it.isCan && it.isEcu(ecu) })
    }
    override fun toString() = "EngineSerial"
}

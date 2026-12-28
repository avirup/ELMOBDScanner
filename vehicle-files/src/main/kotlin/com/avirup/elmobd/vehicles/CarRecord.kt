package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.SavedFacts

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
    val facts: SavedFacts = SavedFacts()
) {
    // A null id means "none of these".
    data class FileDecision(val id: String?)

    // For display. Null when it has never answered.
    val lastSeen: Long? get() = facts.protocol?.at

    // Keep the VIN out of messages.
    override fun toString() = "CarRecord($id)"
}

// The last protocol is only a hint, because the adapter may sit in another car.
data class AdapterRecord(val address: String, val name: String? = null, val firmware: String? = null,
                         val protocol: Protocol? = null, val lastUsed: Long = 0) {
    override fun toString() = "AdapterRecord"
}

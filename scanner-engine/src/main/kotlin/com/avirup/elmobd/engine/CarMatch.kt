package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.EngineSerial

enum class IdentityReview { Replacement, Transfer, Ambiguous, Link }

fun DiscoveryResult.engineSerial(main: String?): EngineSerial? {
    val serial = identity.serial(main ?: return null) as? Evidence.Known ?: return null
    val origin = serial.origin
    if (origin.source != Source.Connection || serial.value in identity.calibrationsByEcu[main].orEmpty()) return null
    return EngineSerial(serial.value, main, origin.at ?: return null, origin.adapter?.text)
}

// Compare independent keys before restoring anything from a saved car.
internal class CarMatch(cars: Collection<CarRecord>, val vin: String?, val serial: EngineSerial?) {
    private val byVin = if (vin == null) emptyList() else cars.filter { it.vin == vin }
    private val bySerial = if (serial == null) emptyList() else cars.filter { it.engineSerial?.value == serial.value }
    val vinOwner = byVin.singleOrNull()
    private val serialOwner = bySerial.singleOrNull()
    val review = when {
        byVin.size > 1 || bySerial.size > 1 -> IdentityReview.Ambiguous
        vin != null && serialOwner != null && serialOwner.id != vinOwner?.id &&
            (vinOwner != null || serialOwner.vin != null) -> IdentityReview.Transfer
        serial != null && vinOwner?.engineSerial?.let { it.value != serial.value } == true ->
            IdentityReview.Replacement
        else -> null
    }
    val match = if (review == null) vinOwner ?: serialOwner else null
}

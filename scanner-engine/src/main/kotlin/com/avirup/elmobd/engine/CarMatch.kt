package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.EngineSerial

fun DiscoveryResult.engineSerial(main: String?): EngineSerial? {
    val serial = identity.serial(main ?: return null) as? Evidence.Known ?: return null
    val origin = serial.origin
    if (origin.source != Source.Connection || serial.value in identity.calibrationsByEcu[main].orEmpty()) return null
    return EngineSerial(serial.value, main, origin.at ?: return null, origin.adapter?.text)
}

internal fun Collection<CarRecord>.bySerial(serial: EngineSerial?): CarRecord? =
    if (serial == null) null else singleOrNull { it.engineSerial?.value == serial.value }

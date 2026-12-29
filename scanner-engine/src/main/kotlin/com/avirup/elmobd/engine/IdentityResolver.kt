package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.MainEcu

// Which car it is. Choices return only for a known one.
sealed interface CarIdentity {
    // Not read yet.
    data object Unknown : CarIdentity
    data class Known(val vin: String) : CarIdentity
    data object BySerial : CarIdentity
    // No usable VIN. The driver may still recognise a saved car.
    data object Provisional : CarIdentity
}

internal object IdentityResolver {
    fun identity(found: DiscoveryResult, main: MainEcu, recognised: Boolean = false): CarIdentity {
        val vin = found.identity.freshVin((main as? MainEcu.Found)?.ecu)
        return if (vin != null) CarIdentity.Known(vin)
        else if (recognised && found.engineSerial((main as? MainEcu.Found)?.ecu) != null) CarIdentity.BySerial
        else if (found.identity.complete) CarIdentity.Provisional else CarIdentity.Unknown
    }
}

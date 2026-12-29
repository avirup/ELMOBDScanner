package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.MainEcu

// Which car it is. Choices return only for a known one.
sealed interface CarIdentity {
    // Not read yet.
    data object Unknown : CarIdentity
    data class Known(val vin: String) : CarIdentity
    // No usable VIN. The driver may still recognise a saved car.
    data object Provisional : CarIdentity
}

internal object IdentityResolver {
    fun identity(found: DiscoveryResult, main: MainEcu): CarIdentity {
        val vin = found.identity.carVin((main as? MainEcu.Found)?.ecu)
        return if (vin != null) CarIdentity.Known(vin)
        else if (found.identity.complete) CarIdentity.Provisional else CarIdentity.Unknown
    }
}

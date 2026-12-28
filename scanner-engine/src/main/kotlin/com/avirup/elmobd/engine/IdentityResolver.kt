package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.MainEcu

// Which car it is. Choices return only for a known one.
sealed interface CarIdentity {
    // Not read yet.
    data object Unknown : CarIdentity
    data class Known(val vin: String) : CarIdentity
    // The car gives no usable VIN. Everything works, but nothing is brought back from an earlier connection.
    data object Provisional : CarIdentity
}

// For one connection. "before" is what earlier connections found.
internal class IdentityResolver(private val before: DiscoveryResult) {
    // Never for facts that already belong to a new scope.
    fun isOtherCar(found: DiscoveryResult, main: MainEcu) =
        found.vehicle === before.vehicle && found.isOtherCar(before, (main as? MainEcu.Found)?.ecu)

    // A VIN from before a reconnect counts until a complete reply says otherwise.
    fun identity(found: DiscoveryResult, main: MainEcu): CarIdentity {
        val vin = found.identity.carVin((main as? MainEcu.Found)?.ecu)
        return if (vin != null) CarIdentity.Known(vin)
        else if (found.identity.complete) CarIdentity.Provisional else CarIdentity.Unknown
    }
}

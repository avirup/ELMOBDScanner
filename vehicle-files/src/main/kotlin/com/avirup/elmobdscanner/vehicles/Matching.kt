package com.avirup.elmobdscanner.vehicles

// What generic pairing found. An unknown value stays null and never counts as equal.
data class VehicleFacts(val protocol: String, val ecu: String, val calibration: String?)

// Confirm means the driver must pick the car by name and one parked check must pass.
// Neither level sends anything. The test runner checks again before its first request.
enum class MatchLevel { Exact, Confirm }

fun matchLevel(rules: List<MatchRule>, facts: VehicleFacts): MatchLevel? {
    val here = rules.filter { it.protocol == facts.protocol && it.ecu == facts.ecu }
    return when {
        facts.calibration != null && here.any { facts.calibration in it.calibrations } -> MatchLevel.Exact
        here.any { it.check != null } -> MatchLevel.Confirm
        else -> null
    }
}

// The better level wins. More than one entry means the driver chooses.
fun bestMatches(entries: List<CatalogueEntry>, facts: VehicleFacts): Pair<MatchLevel, List<CatalogueEntry>>? {
    val levels = entries.mapNotNull { e -> matchLevel(e.matches, facts)?.let { it to e } }
    val best = levels.minOfOrNull { it.first } ?: return null
    return best to levels.filter { it.first == best }.map { it.second }
}

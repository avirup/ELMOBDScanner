package com.avirup.elmobd.core

// The ECU that runs the engine. A gearbox can also report speed and coolant, so neither those nor the first
// reply decide.
sealed interface MainEcu {
    // The driver has to choose. Empty as long as no ECU was heard.
    data class Open(val candidates: Set<String>) : MainEcu
    data class Found(val ecu: String, val byDriver: Boolean) : MainEcu

    companion object {
        // Fuel trim, manifold pressure, ignition timing and air flow.
        private val engineOnly = listOf(0x06, 0x07, 0x0B, 0x0E, 0x10)

        fun of(found: DiscoveryResult, chosen: String? = null): MainEcu {
            // An ECU from an earlier connection still counts, or its silence would make a gearbox the main ECU.
            // One that refuses its first list for good has no standard readings at all.
            val all = (found.described + found.ecus).filterTo(mutableSetOf()) { found.page(it, 0) !is Evidence.Unsupported }
            if (chosen != null && chosen in all) return Found(chosen, byDriver = true)
            all.singleOrNull()?.let { return Found(it, byDriver = false) }
            val engines = all.filterTo(mutableSetOf()) { ecu -> engineOnly.any { found.support(ecu, it) is Evidence.Known } }
            if (all.all { it in found.described }) engines.singleOrNull()?.let { return Found(it, byDriver = false) }
            return Open(buildSet { addAll(engines.ifEmpty { all }) })
        }
    }
}

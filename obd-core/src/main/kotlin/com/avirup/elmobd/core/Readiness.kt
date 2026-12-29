package com.avirup.elmobd.core

// PID 01 of one ECU: the warning light, how many codes it has stored, and which emission checks have finished
// since the codes were last cleared.
class Readiness(bytes: List<Int>) {
    // "id" names the check in comparisons. The name is only for showing.
    data class Check(val id: Int, val name: String, val complete: Boolean)

    val warningLight: Boolean
    val count: Int
    // Only the checks that this car has.
    val checks: List<Check>

    init {
        require(bytes.size == WIDTH)
        bytes.requireBytes()
        warningLight = bytes[0] and 0x80 != 0
        count = bytes[0] and 0x7F
        val others = if (bytes[1] and 0x08 != 0) diesel else petrol
        checks = buildList {
            for ((bit, name) in always.withIndex()) if (bytes[1] shr bit and 1 == 1)
                add(Check(bit, name, bytes[1] shr (bit + 4) and 1 == 0))
            // A reserved bit has no name and says nothing.
            for ((bit, name) in others.withIndex()) if (name != null && bytes[2] shr bit and 1 == 1)
                add(Check(OTHERS + bit, name, bytes[3] shr bit and 1 == 0))
        }
    }

    companion object {
        const val PID = 0x01
        const val WIDTH = 4
        private const val OTHERS = 8
        // In the order of their bits, from the lowest.
        private val always = listOf("Misfire", "Fuel system", "Components")
        private val petrol = listOf("Catalyst", "Heated catalyst", "Fuel vapour system", "Secondary air",
            "Air conditioning or particle filter", "Oxygen sensor", "Oxygen sensor heater", "Exhaust gas recirculation or valve timing")
        private val diesel = listOf("NMHC catalyst", "NOx aftertreatment", null, "Boost pressure",
            null, "Exhaust gas sensor", "Particle filter", "Exhaust gas recirculation or valve timing")
    }
}

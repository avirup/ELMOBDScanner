package com.avirup.elmobd.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// Values that change quickly while driving.
private val quickValues = setOf("engine.rpm", "vehicle.speed", "intake.throttle", "intake.map")
val Capability.quick get() = measurement.id in quickValues

internal data class PollingDemand(
    val intervals: Map<Capability, Duration>,
    val visible: Set<ValueKey>,
    val recording: Boolean
) {
    companion object {
        val QUICK = 1.seconds

        // "screen" already names the actual ECU of every value.
        fun merge(available: List<Capability>, screen: Map<ValueKey, Duration>, recording: Boolean): PollingDemand {
            val shown = mutableSetOf<ValueKey>()
            val wanted = buildMap<Capability, Duration> {
                for (cap in available) {
                    val key = cap.key
                    val display = screen[key]
                    if (display != null) shown += key
                    val background = if (recording && cap.request.isStandard) cap.background else null
                    listOfNotNull(display, background).minOrNull()?.let { put(cap, it) }
                }
            }
            return PollingDemand(wanted, shown, recording)
        }

        // How often a trip needs a value that is not on the screen.
        private val Capability.background: Duration get() = if (quick) QUICK else when (measurement.id) {
            "engine.load", "engine.absoluteLoad", "ignition.advance", "fuel.stft1", "emissions.oxygen1",
            "emissions.oxygen1Trim", "intake.maf", "fuel.rate" -> 2.seconds
            "emissions.mil", "emissions.faultCount", "emissions.milDistance", "emissions.clearDistance",
            "emissions.compliance", "emissions.oxygenSensors", "emissions.warmups", "fuel.type" -> 60.seconds
            else -> 10.seconds
        }
    }
}

package com.avirup.elmobd.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal data class PollingDemand(
    val intervals: Map<Capability, Duration>,
    val visible: Set<ValueKey>,
    val recording: Boolean
) {
    companion object {
        fun merge(available: List<Capability>, main: String?, screen: Map<ValueKey, Duration>, recording: Boolean): PollingDemand {
            val shown = mutableSetOf<ValueKey>()
            val wanted = buildMap<Capability, Duration> {
                for (cap in available) {
                    val key = cap.key
                    val indirect = if (cap.ecu == main) screen[key.copy(ecu = null)] else null
                    val display = listOfNotNull(screen[key], indirect).minOrNull()
                    if (display != null) shown += key
                    val background = if (recording && cap.request.isStandard) interval(key.id) else null
                    listOfNotNull(display, background).minOrNull()?.let { put(cap, it) }
                }
            }
            return PollingDemand(wanted, shown, recording)
        }

        fun interval(id: String): Duration = when (id) {
            "engine.rpm", "vehicle.speed", "intake.throttle", "intake.map" -> 1.seconds
            "engine.load", "engine.absoluteLoad", "ignition.advance", "fuel.stft1", "emissions.oxygen1",
            "emissions.oxygen1Trim", "intake.maf", "fuel.rate" -> 2.seconds
            "emissions.mil", "emissions.faultCount", "emissions.milDistance", "emissions.clearDistance",
            "emissions.compliance", "emissions.oxygenSensors", "emissions.warmups", "fuel.type" -> 60.seconds
            else -> 10.seconds
        }
    }
}

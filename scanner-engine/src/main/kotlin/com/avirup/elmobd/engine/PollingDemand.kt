package com.avirup.elmobd.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// What the screen shows. "large" is the one value that fills it, if any.
data class Wanted(val shown: Set<ValueKey> = emptySet(), val large: ValueKey? = null) {
    internal val all get() = if (large != null) shown + large else shown
}

// What is asked: everything shown, and during a trip every standard reading.
internal object PollingDemand {
    // "wanted" already names the actual ECU of every value.
    fun of(available: List<Capability>, wanted: Wanted, recording: Boolean): Map<Capability, Urgency> {
        val shown = wanted.all
        return buildMap {
            for (cap in available) {
                val screen = if (cap.key in shown) ReadingPriority.of(cap.measurement.id, cap.key == wanted.large) else null
                val trip = if (recording && cap.request.isStandard) cap.background else null
                val urgency = if (screen != null && trip != null) screen.and(trip) else screen ?: trip
                if (urgency != null) put(cap, urgency)
            }
        }
    }

    // How often a trip needs a value that is not on the screen. The two speeds keep their level.
    private val Capability.background: Urgency get() {
        val id = measurement.id
        if (id == "engine.rpm" || id == "vehicle.speed") return Urgency(1, 1.seconds, 2.seconds)
        val every: Duration = when (id) {
            "intake.throttle", "intake.map" -> 1.seconds
            "engine.load", "engine.absoluteLoad", "ignition.advance", "fuel.stft1", "emissions.oxygen1",
            "emissions.oxygen1Trim", "intake.maf", "fuel.rate" -> 2.seconds
            "emissions.mil", "emissions.faultCount", "emissions.milDistance", "emissions.clearDistance",
            "emissions.compliance", "emissions.oxygenSensors", "emissions.warmups", "fuel.type" -> 60.seconds
            else -> 10.seconds
        }
        return Urgency(Urgency.BACKGROUND, every, every * 3)
    }
}

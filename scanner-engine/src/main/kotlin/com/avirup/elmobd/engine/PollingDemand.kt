package com.avirup.elmobd.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// What the screen shows. "large" is the one value that fills it, if any.
data class Wanted(val shown: Set<ValueKey> = emptySet(), val large: ValueKey? = null) {
    internal val all get() = if (large != null) shown + large else shown
}

// The longest wait between two recorded values that is still normal. A longer one is a break in a trip's graph.
// Only standard readings are asked in the background, so the others are recorded at the pace of the screen.
// "waits" are those of the trip itself, because a slow adapter cannot keep the wanted pace.
fun tripBreak(id: String, standard: Boolean, waits: List<Duration>): Duration {
    val wanted = (if (standard) PollingDemand.background(id) else ReadingPriority.of(id)).lasts
    val baseline = maxOf(5.seconds, wanted)
    // A few isolated readings cannot establish a pace. Never let pauses set an unbounded limit.
    if (waits.size < 3) return baseline
    val usual = waits.sorted()[(waits.size - 1) / 2]
    return (usual * 2.5).coerceIn(baseline, baseline * 2)
}

// What is asked: everything shown, and during a trip every standard reading.
internal object PollingDemand {
    // Beyond the first two, or an engine with many sensors would slow down the rest of the trip.
    private val moreSensors = (3..8).flatMap {
        listOf("emissions.oxygen$it", "emissions.oxygen${it}Trim", "emissions.lambda$it", "emissions.lambda${it}Voltage",
            "emissions.pumpLambda$it", "emissions.pumpCurrent$it")
    }.toSet()

    // "wanted" already names the actual ECU of every value.
    fun of(available: List<Capability>, wanted: Wanted, recording: Boolean): Map<Capability, Urgency> {
        val shown = wanted.all
        return buildMap {
            for (cap in available) {
                val screen = if (cap.key in shown) ReadingPriority.of(cap.measurement.id, cap.key == wanted.large) else null
                val trip = if (recording && cap.request.isStandard) background(cap.measurement.id) else null
                val urgency = if (screen != null && trip != null) screen.and(trip) else screen ?: trip
                if (urgency != null) put(cap, urgency)
            }
        }
    }

    // While the Playground runs, only this and its blocks are asked. All have the same level, so everything takes its
    // turn. The known readings are what a block is compared with.
    val block = Urgency(1, 200.milliseconds, 2.seconds)
    // Only for these can a test wait.
    val compared = setOf(ENGINE_SPEED, ROAD_SPEED, "intake.map", "intake.throttle", "intake.maf", "engine.load", "engine.coolant", "intake.temperature")
    fun known(available: List<Capability>, main: String?): Map<Capability, Urgency> = buildMap {
        val own = available.filter { it.ecu == main && it.request.isStandard }
        val pressure = own.any { it.measurement.id == "intake.map" }
        for (cap in own) when (cap.measurement.id) {
            ENGINE_SPEED, ROAD_SPEED -> put(cap, block)
            "intake.map", "intake.throttle", "engine.load" -> put(cap, Urgency(1, 1.seconds, 3.seconds))
            // Says about the same as the pressure, which most engines have instead.
            "intake.maf" -> if (!pressure) put(cap, Urgency(1, 1.seconds, 3.seconds))
            "engine.coolant", "intake.temperature" -> put(cap, Urgency(1, 10.seconds, 30.seconds))
        }
    }

    // How often a trip needs a value that is not on the screen. The two speeds keep their level.
    fun background(id: String): Urgency {
        if (id == ENGINE_SPEED || id == ROAD_SPEED) return Urgency(1, 1.seconds, 2.seconds)
        val every: Duration = when (id) {
            "intake.throttle", "intake.map" -> 1.seconds
            "engine.load", "engine.absoluteLoad", "ignition.advance", "fuel.stft1", "emissions.oxygen1",
            "emissions.oxygen1Trim", "intake.maf", "fuel.rate", "engine.torque" -> 2.seconds
            "emissions.mil", "emissions.faultCount", "emissions.milDistance", "emissions.clearDistance",
            "emissions.compliance", "emissions.oxygenSensors", "emissions.warmups", "fuel.type", "emissions.oxygenSensors4",
            "emissions.milTime", "emissions.clearTime", "engine.torqueReference", "emissions.secondaryAir" -> 60.seconds
            in moreSensors -> 60.seconds
            else -> 10.seconds
        }
        return Urgency(Urgency.BACKGROUND, every, every * 3)
    }
}

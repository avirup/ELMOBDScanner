package com.avirup.elmobd.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// How urgent one reading is. A lower level goes first. "every" is the wanted pace, and "limit" the longest wait
// when the adapter cannot keep up.
internal data class Urgency(val level: Int, val every: Duration, val limit: Duration) {
    init { require(every.isPositive() && limit >= every && limit.isFinite()) { "Impossible pace" } }

    // How long a value counts as current. Longer than the limit, or a slow adapter would make normal values look old.
    val lasts get() = maxOf(Timing.STALE, limit * 1.5)

    // Only a trip needs it.
    val background get() = level == BACKGROUND

    fun and(other: Urgency) = Urgency(minOf(level, other.level), minOf(every, other.every), minOf(limit, other.limit))

    companion object {
        // After everything that is shown.
        const val BACKGROUND = 6
    }
}

// The one list for all screens (R21).
internal object ReadingPriority {
    private val levels = listOf(
        Urgency(1, 400.milliseconds, 1.seconds),
        Urgency(2, 500.milliseconds, 2.seconds),
        Urgency(3, 1.seconds, 4.seconds),
        Urgency(4, 3.seconds, 8.seconds),
        Urgency(5, 30.seconds, 60.seconds)
    )
    private val others = levels[3]
    private val known = buildMap {
        fun add(urgency: Urgency, vararg ids: String) { for (id in ids) put(id, urgency) }
        add(levels[0], ENGINE_SPEED, ROAD_SPEED)
        add(levels[1], "intake.map", "intake.throttle", "intake.relativeThrottle", "driver.pedalD")
        // Takes its own request, so it is wanted less often than its neighbours.
        add(Urgency(2, 1.seconds, 2.seconds), GEAR)
        add(levels[2], "engine.load", "ignition.advance", "intake.maf", "fuel.rate", "engine.torque", "engine.torqueDemand",
            "intake.throttleB", "intake.throttleC", "intake.throttleCommand", "driver.pedalE", "driver.pedalF", "driver.relativePedal")
        // These hardly change.
        add(levels[4], "fuel.level", "fuel.type", "fuel.ethanol", "environment.barometer", "engine.runtime",
            "emissions.mil", "emissions.faultCount", "emissions.milDistance", "emissions.clearDistance",
            "emissions.compliance", "emissions.oxygenSensors", "emissions.warmups", "emissions.oxygenSensors4",
            "emissions.milTime", "emissions.clearTime", "environment.ambient", "engine.torqueReference")
    }

    // "large" is a value that fills the screen. It moves up one level.
    fun of(id: String, large: Boolean = false): Urgency {
        val own = known[id] ?: others
        return if (large) own.and(levels[(own.level - 2).coerceAtLeast(0)]) else own
    }
}

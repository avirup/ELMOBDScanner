package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.Condition

// What the car said last. Null when it is missing or too old, which is never the same as zero. "hasRpm" is false for a
// car that offers no engine speed at all, such as an electric one.
class CarNow(val rpm: Double?, val speed: Double?, val hasRpm: Boolean = true)

object TestConditions {
    private const val RUNNING = 400.0
    // A cold engine idles faster.
    private const val IDLE = 1_600.0

    // Why the test cannot go on. Null when it can. "started" is false before the first step.
    fun problem(condition: Condition, now: CarNow, started: Boolean): String? {
        // On the move nothing is asked, and the recording holds the speed.
        if (condition == Condition.Moving && started) return null
        if (now.speed == null) return "The road speed is missing."
        if (now.speed != 0.0) return "The car must stand still."
        if (!now.hasRpm) return if (condition == Condition.Revving) "This car does not report an engine speed." else null
        if (now.rpm == null) return "The engine speed is missing."
        return when (condition) {
            Condition.EngineOff -> if (now.rpm == 0.0) null else "Switch the engine off, but leave the ignition on."
            Condition.Idle -> if (now.rpm < RUNNING) "Start the engine." else if (now.rpm > IDLE) "Let the engine idle." else null
            Condition.Revving, Condition.Moving -> if (now.rpm < RUNNING) "Start the engine." else null
        }
    }
}

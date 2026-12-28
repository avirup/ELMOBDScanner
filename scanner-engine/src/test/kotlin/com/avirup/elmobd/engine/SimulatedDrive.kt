package com.avirup.elmobd.engine

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

// One moment of a drive, in seconds.
internal class DriveMoment(val at: Double, val rpm: Double, val speed: Double)

// City driving with stops, clutch slip and gear changes. "ratios" empty means a gearbox without fixed gears.
internal class SimulatedDrive(private val ratios: List<Double>, seed: Int, private val first: Int = 0, private val skipped: Int? = null) {
    private val random = Random(seed)
    private val moments = mutableListOf<DriveMoment>()
    private var speed = 0.0

    private fun wobble(size: Double) = (random.nextDouble() + random.nextDouble() - 1) * size
    private fun next(rpm: Double) {
        // The car reports whole km/h.
        moments += DriveMoment(moments.size * STEP, max(0.0, rpm * (1 + wobble(0.006))), max(0.0, floor(speed)))
    }
    private fun during(from: Double, to: Double, step: () -> Unit) = repeat((random.nextDouble(from, to) / STEP).toInt()) { step() }

    fun run(starts: Int): List<DriveMoment> {
        repeat(starts) {
            speed = 0.0
            during(3.0, 12.0) { next(850.0) }
            val target = listOf(25, 40, 50, 60, 70, 90)[random.nextInt(6)].toDouble()
            val pull = random.nextDouble(3.0, 6.5)
            if (ratios.isEmpty()) stepless(target, pull) else manual(target, pull)
        }
        return moments
    }

    private fun manual(target: Double, pull: Double) {
        var gear = first
        var slipping = true
        while (speed < target) {
            speed += pull * STEP / (1 + gear * 0.45)
            val locked = speed * ratios[gear]
            if (slipping && locked < 1500) { next(1500.0); continue }
            slipping = false
            next(locked)
            if (gear == ratios.lastIndex || locked < 2300 || random.nextInt(8) != 0) continue
            gear += if (gear + 1 == skipped && gear + 2 <= ratios.lastIndex) 2 else 1
            val after = speed * ratios[gear]
            val ticks = random.nextInt(10, 24)
            repeat(ticks) { i ->
                speed -= 0.4 * STEP
                next(max(900.0, locked + (after - locked) * i / ticks))
            }
        }
        during(5.0, 40.0) { speed += wobble(0.1); next(speed * ratios[gear]) }
        while (speed > 0) {
            speed -= random.nextDouble(3.6, 7.2) * STEP
            next((speed * ratios[gear]).let { if (it > 1050) it else 850.0 })
        }
    }

    private fun stepless(target: Double, pull: Double) {
        while (speed < target) {
            speed += pull * STEP / (1 + speed / 60)
            next(max(1100.0, speed * min(150.0, max(28.0, (1300 + pull * 70) / speed))))
        }
        during(5.0, 40.0) { speed += wobble(0.1); next(max(1050.0, 900 + speed * 9)) }
        while (speed > 0) {
            speed -= 4 * STEP
            next(max(850.0, speed * 40))
        }
    }

    companion object { const val STEP = 0.05 }
}

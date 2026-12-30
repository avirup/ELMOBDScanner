package com.avirup.elmobd.engine

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// A petrol car whose block 2101 changes while the driver revs the engine. The place and meaning of every byte is known,
// so a test can compare what the Playground makes of it. "seconds" is the time of the car.
internal class SimulatedCar(seed: Int = 1, private val seconds: () -> Double) {
    private val random = Random(seed)
    // Every 2101 the car has sent, in this order.
    val said = mutableListOf<List<Int>>()

    // Ten seconds at idle, then ten seconds of revving.
    fun rpm(at: Double) = 850 + if (at % 20 < 10) 0.0 else 1500 * sin((at % 20 - 10) / 10 * PI)
    fun coolant(at: Double) = minOf(90.0, 40 + at / 10)

    // What each byte is: engine speed, road speed, coolant, a constant, noise, a copy of the engine speed, and a rival that
    // only looks like it because it follows one second later.
    fun block(at: Double): List<Int> {
        fun word(value: Double) = (value * 4).roundToInt().let { listOf(it / 256, it % 256) }
        return word(rpm(at)) + listOf(0, (coolant(at) + 40).roundToInt(), 0x5A, random.nextInt(256)) + word(rpm(at)) +
            ((rpm(maxOf(0.0, at - 1)) - 800) / 8).roundToInt().coerceIn(0, 255)
    }

    // Null for what this car does not offer. 2102 is refused at the moment.
    fun answer(command: String): String? {
        val at = seconds()
        return when {
            command == "2101" -> frames("7E8", listOf(0x61, 1) + block(at).also { said += it })
            command == "2102" -> "7E8037F2122"
            command == "0100" -> null
            command.startsWith("01") -> {
                val data = command.drop(2).chunked(2).flatMap { pid ->
                    when (pid) {
                        "0C" -> (rpm(at) * 4).roundToInt().let { listOf(0x0C, it / 256, it % 256) }
                        "0D" -> listOf(0x0D, 0)
                        "05" -> listOf(0x05, (coolant(at) + 40).roundToInt())
                        else -> return null
                    }
                }
                frames("7E8", listOf(0x41) + data)
            }
            else -> null
        }
    }

    companion object {
        const val BYTES = 9
        // It lists coolant, engine speed and road speed.
        val start = mapOf("0100" to "7E806410008180000")
    }
}

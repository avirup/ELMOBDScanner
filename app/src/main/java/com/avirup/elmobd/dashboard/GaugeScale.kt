package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.vehicles.GaugeLimits
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

// The scale of a dial, bar or trend. "redFrom" is null when nobody knows a limit.
internal data class GaugeScale(val low: Double, val high: Double, val redFrom: Double? = null, val inThousands: Boolean = false) {
    // Large engine speeds are marked 0 to 7 instead of 0 to 7000.
    val thousands = inThousands && high >= 3000

    // From 0 at the lowest to 1 at the highest value. Beyond the ends it stays there.
    fun position(value: Double) = ((value - low) / (high - low)).coerceIn(0.0, 1.0).toFloat()
    val red: Float? = redFrom?.let(::position)

    // A round distance that gives at most this many parts.
    fun step(most: Int): Double {
        val least = (high - low) / most
        val power = 10.0.pow(floor(log10(least)))
        return power * listOf(1, 2, 5, 10).first { it * power >= least * 0.999 }
    }

    // Round numbers inside the scale.
    fun marks(step: Double): List<Double> =
        (ceil(low / step - TINY).toInt()..floor(high / step + TINY).toInt()).map { it * step }

    fun text(mark: Double, step: Double): String {
        val scaled = if (thousands) mark / 1000 else mark
        val apart = if (thousands) step / 1000 else step
        val decimals = if (apart > 0.999) 0 else if (apart > 0.0999) 1 else 2
        // A tiny negative value must not become "-0".
        return "%.${decimals}f".format(Locale.ROOT, if (abs(scaled) < apart / 2) 0.0 else scaled)
    }

    companion object {
        private const val TINY = 1e-6

        // What is not known about this car comes from the general scale.
        fun of(id: String, measurement: Measurement?, limits: GaugeLimits): GaugeScale {
            val general = generalScale(id, measurement)
            val low = limits.low ?: minOf(general.start, limits.high?.let { it - 1 } ?: general.start)
            val high = limits.high ?: if (general.endInclusive > low) general.endInclusive else low + (general.endInclusive - general.start)
            return GaugeScale(low, high, limits.redFrom?.takeIf { it > low && it < high }, measurement?.unit == "rpm")
        }
    }
}

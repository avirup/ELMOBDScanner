package com.avirup.elmobdscanner

import java.util.Locale

// These patterns are correlated with driver observations on the Eon. Unknown
// layouts are deliberately excluded, including unseen combinations of bits.
internal enum class AccessoryState(val ac: Boolean, val fan: Boolean) {
    Quiet(false, false), Fan(false, true), Cooling(true, true)
}

internal fun accessoryState(byte: Int?) = when (byte) {
    0x00 -> AccessoryState.Quiet
    0x20 -> AccessoryState.Fan
    0x27 -> AccessoryState.Cooling
    else -> null
}

internal fun flagByte(payload: String?): Int? =
    payload?.takeIf { it.length == 16 && it.any { c -> c != '0' } && it.all { c -> c.digitToIntOrNull(16) != null } }
        ?.substring(8, 10)?.toIntOrNull(16)

internal fun Boolean?.onOff() = when (this) {
    true -> "On"
    false -> "Off"
    null -> "—"
}

internal data class ActivityStats(val coveredMs: Long, val acMs: Long, val fanMs: Long) {
    fun duration(ms: Long): String {
        val seconds = (ms + 500) / 1000
        return "%d:%02d:%02d".format(Locale.US, seconds / 3600, seconds / 60 % 60, seconds % 60)
    }
    fun duty(ms: Long) = "%.1f%%".format(Locale.US, 100.0 * ms / coveredMs)
}

// The same state machine runs on the serial writer and on older recordings.
// The caller supplies monotonic response timestamps, including for graph markers.
internal class DriveMonitor(private val emit: (Long, String) -> Unit) {
    private enum class Engine { Unknown, Running, Low, Near, Stopped }
    private var engine = Engine.Unknown
    private var rpmTime = -1L
    private var speedTime = -1L
    private var speed = Double.NaN
    private var dipping = false
    private var voltageTime = -1L
    private val voltages = mutableListOf<Double>()
    private var rpm = 0.0
    private var runningSamples = 0
    private var lowSamples = 0
    private var idleSamples = 0
    private var idleVolts = 0.0
    private var elevatedSamples = 0
    private var elevatedVolts = 0.0
    private var near = 0
    private var restarts = 0
    private var dips = 0
    private var stops = 0
    private var flags: AccessoryState? = null
    private var flagTime = -1L
    private var covered = 0L
    private var acTime = 0L
    private var fanTime = 0L
    private fun count(dt: Long, state: AccessoryState) {
        covered += dt
        if (state.ac) acTime += dt
        if (state.fan) fanTime += dt
    }

    fun gap() {
        engine = Engine.Unknown
        speedTime = -1
        rpmTime = -1
        dipping = false
        flags = null
    }

    private var engineSource: String? = null
    fun accept(ms: Long, command: String, source: String, quality: String, value: String) {
        if (command == "2104") {
            val byte = if (source == "7E8" && quality == "unscaled") flagByte(value) else null
            accessories(ms, accessoryState(byte))
            return
        }
        if (command != "010C" && command != "010D" && command != "0142") return
        if (quality == "derived") return
        if (engineSource == null && quality == "valid") engineSource = source
        if (source != engineSource && source != "Unknown") return
        val n = if (source == engineSource && quality == "valid") value.toDoubleOrNull()?.takeIf { it.isFinite() } else null
        when (command) {
            "010D" -> {
                speed = n ?: Double.NaN
                speedTime = ms
            }
            "010C" -> {
                if (n == null || n !in 0.0..10000.0) {
                    rpmTime = -1
                    return
                }
                if (rpmTime < 0 || ms - rpmTime > 5000) {
                    engine = Engine.Unknown
                    dipping = false
                }
                rpmTime = ms
                rpm = n
                val stationary = speedTime >= 0 && ms - speedTime in 0..3000 && speed == 0.0
                when {
                    n == 0.0 -> {
                        if (engine != Engine.Unknown && engine != Engine.Stopped) {
                            stops++
                            emit(ms, "Zero RPM · possible stall or shutdown")
                            engine = Engine.Stopped
                        }
                        dipping = false
                    }
                    n >= 700 -> {
                        when (engine) {
                            Engine.Stopped -> { restarts++; emit(ms, "Engine restarted") }
                            Engine.Low, Engine.Near -> emit(ms, "RPM recovered")
                            else -> Unit
                        }
                        engine = Engine.Running
                    }
                    engine == Engine.Unknown || engine == Engine.Stopped -> Unit
                    n < 600 && engine != Engine.Near -> {
                        near++
                        engine = Engine.Near
                        emit(ms, "Near stall · ${n.toInt()} rpm")
                    }
                    stationary && engine == Engine.Running -> {
                        engine = Engine.Low
                        emit(ms, "Low idle · ${n.toInt()} rpm")
                    }
                }
            }
            "0142" -> {
                if (n == null || n !in 1.0..30.0) return
                voltages.add(n)
                if (rpmTime < 0 || ms - rpmTime !in 0..3000 || engine == Engine.Unknown || engine == Engine.Stopped) return
                runningSamples++
                if (rpm < 1000) { idleSamples++; idleVolts += n }
                if (rpm >= 1500) { elevatedSamples++; elevatedVolts += n }
                if (ms - voltageTime > 30000) dipping = false
                voltageTime = ms
                if (n < 12.6) {
                    lowSamples++
                    if (!dipping) {
                        dips++
                        emit(ms, "Voltage dip · %.3f V".format(Locale.US, n))
                    }
                    dipping = true
                } else if (n >= 12.8) dipping = false
            }
        }
    }

    private fun accessories(ms: Long, current: AccessoryState?) {
        val previous = flags
        val dt = ms - flagTime
        flags = current
        flagTime = ms
        if (current == null) return
        if (previous == null || dt !in 1..21000) {
            if (current.fan) emit(ms, if (current.ac) "AC + fan observed (inferred)" else "Fan observed (inferred)")
            return
        }
        // Assign half of the interval to each endpoint on a transition.
        count(dt / 2, previous)
        count(dt - dt / 2, current)
        if (previous != current) {
            val label = when {
                previous.fan == current.fan -> "AC ${current.ac.onOff()}"
                previous.ac == current.ac -> "Fan ${current.fan.onOff()}"
                else -> "AC + fan ${current.ac.onOff()}"
            }
            emit(ms, "$label (inferred)")
        }
    }

    fun activity() = ActivityStats(covered, acTime, fanTime)

    fun summary(): List<Pair<String,String>> = buildList {
        fun volts(v: Double) = "%.3f V".format(Locale.US, v)
        if (voltages.isNotEmpty()) {
            val sorted = voltages.sorted()
            add("ECU voltage range" to "%.2f–%.2f V".format(Locale.US, sorted.first(), sorted.last()))
            add("Median ECU voltage" to volts((sorted[(sorted.size-1)/2]+sorted[sorted.size/2])/2))
            if (idleSamples > 0) add("Mean below 1,000 rpm" to volts(idleVolts / idleSamples))
            if (elevatedSamples > 0) add("Mean at 1,500+ rpm" to volts(elevatedVolts / elevatedSamples))
            if (runningSamples > 0) {
                add("Below 12.6 V while running" to "$lowSamples / $runningSamples samples")
                add("Voltage dip events" to dips.toString())
            }
        }
        add("Near stalls" to near.toString())
        add("Zero RPM / restarts" to "$stops / $restarts")
        with(activity()) {
            if (coveredMs > 0) {
                add("2104 coverage" to duration(coveredMs))
                add("AC activity · inferred" to duration(acMs))
                add("AC duty · inferred" to duty(acMs))
                add("Fan activity · inferred" to duration(fanMs))
                add("Fan duty · inferred" to duty(fanMs))
            }
        }
    }
}

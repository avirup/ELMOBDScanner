package com.avirup.elmobdscanner

import java.util.Locale

internal fun Boolean?.onOff() = when (this) {
    true -> "On"
    false -> "Off"
    null -> "—"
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
    fun gap() {
        engine = Engine.Unknown
        speedTime = -1
        rpmTime = -1
        dipping = false
    }

    private var engineSource: String? = null
    fun accept(ms: Long, command: String, source: String, quality: String, value: String) {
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
    }
}

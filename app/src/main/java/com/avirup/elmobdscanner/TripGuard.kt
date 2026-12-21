package com.avirup.elmobdscanner

// A valid zero, a lost reply and a dropped Bluetooth connection have different meanings.
internal class TripGuard(private val autoEnd: Boolean, private val graceMs: Long, private val speedRequired: Boolean) {
    private var runningSeen = false
    private var zeroSince: Long? = null
    private var lastRpm: Long? = null
    private var stationaryAt: Long? = null
    private var missing = 0

    fun speed(now: Long, kmh: Double?) {
        stationaryAt = if (kmh == 0.0) now else null
        if (stationaryAt == null) zeroSince = null
    }
    enum class Decision { CONTINUE, WAIT, RESUMED, RETRY, FINISH }

    fun gap() {
        missing = 0
        lastRpm = null
        stationaryAt = null
        zeroSince = null
    }

    fun rpm(now: Long, value: Double?): Decision {
        if (value == null) {
            zeroSince = null
            return if (++missing >= 3) Decision.RETRY else Decision.CONTINUE
        }
        missing = 0
        if (lastRpm?.let { now - it > 30_000 } == true) zeroSince = null
        lastRpm = now
        if (value > 0) {
            if (value >= 450) runningSeen = true
            val resumed = zeroSince != null
            zeroSince = null
            return if (resumed) Decision.RESUMED else Decision.CONTINUE
        }
        if (!autoEnd || !runningSeen) return Decision.CONTINUE
        if (speedRequired && stationaryAt?.let { now - it <= 15_000 } != true) {
            zeroSince = null
            return Decision.CONTINUE
        }
        val since = zeroSince
        if (since == null) {
            zeroSince = now
            return Decision.WAIT
        }
        return if (now - since >= graceMs) Decision.FINISH else Decision.CONTINUE
    }
}

internal class TransportLost : java.io.IOException("Scanner connection interrupted")

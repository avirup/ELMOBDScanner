package com.avirup.elmobdscanner

import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

// Input is the app's own live CSV. Only numeric engine samples precede the multiline raw reply.
internal fun isTrip(name: String) = (name.startsWith("Eon-") && name.endsWith("Z.csv")) ||
    Profile.entries.any { name.endsWith("-${it.name}.csv") }

private data class Point(val t: Double, val v: Double)

private fun File.enginePoints(onGap: () -> Unit, accept: (String, Point) -> Unit) {
    val gaps = scannerGaps(this)
    var gap = 0
    var ecu: String? = null
    forEachLine { row ->
    if (!row.hasSamplePrefix()) return@forEachLine
    val c = row.split("\",\"", limit = 11)
    if (c.size != 11 || c[4] !in measurements || c[4] == "ATRV" || c[9] != "valid") return@forEachLine
    if (ecu == null && c[4] in setOf("010C","010D")) ecu = c[5]
    if (c[5] != ecu) return@forEachLine
    val ms = c[2].toLongOrNull() ?: return@forEachLine
    while (gap < gaps.size && gaps[gap] <= ms) {
        onGap()
        gap++
    }
    val t = ms.toDouble()
    val v = c[7].toDoubleOrNull() ?: return@forEachLine
    accept(c[4], Point(t / 1000, v))
    }
}

private class Stats {
    var count = 0
    var mean = 0.0
    private var sum = 0.0
    fun add(v: Double) {
        val delta = v - mean
        mean += delta / ++count
        sum += delta * (v - mean)
    }
    val deviation get() = sqrt(sum / count)
}

private fun fmt(n: Double) = "%.2f".format(java.util.Locale.US, n)

// Skip large gaps. Integration here and in the trip summary uses the phone's monotonic clock.
private fun File.revolutions(): Double {
    var last: Point? = null
    var revs = 0.0
    enginePoints({ last = null }) { cmd, p ->
        if (cmd == "010C") {
            last?.let { if (p.t - it.t in 0.0..3.0) revs += (it.v + p.v) * (p.t - it.t) / 120 }
            last = p
        }
    }
    return revs
}

internal data class TripSettings(
    val ve: Double?, val price: Double?, val co2: Double?, val ratios: List<Double>,
    val mass: Double?, val rolling: Double?, val efficiency: Double?, val correction: Double? = null
)

internal fun tripReport(file: File, settings: TripSettings): String {
    val points = mutableMapOf<String,Point>()
    val idle = Stats()
    val volts = Stats()
    val spec = if (file.name.startsWith("Eon-")) Definitions.eon.engine else null
    val vacuum = Stats()
    val density = Stats()
    val bands = DoubleArray(4)
    val fuel = DoubleArray(4)
    val km = DoubleArray(4)
    val gears = DoubleArray(5)
    var shifts = 0
    var gear = -1
    var gearAt = 0.0
    var divergence = 0.0
    val power = sortedMapOf<Int,Stats>()
    val torque = sortedMapOf<Int,Stats>()
    val rawVolume = Stats()
    var revs = 0.0
    var highLoad = 0.0
    var loadTime = 0.0
    var lug = 0.0
    var drops = 0
    var previousRun = false
    var peak = 0.0
    var rangeMin = Double.POSITIVE_INFINITY
    var rangeMax = 0.0
    var cold: Point? = null
    var warm: Point? = null
    var hot = false
    var cycles = 0
    var running = 0.0
    var modelled = 0.0
    var stationary = 0.0
    var recoveryStart: Double? = null
    val recovery = Stats()
    file.enginePoints({
        points.clear()
        previousRun = false
        recoveryStart = null
        gear = -1
        hot = false
    }) { cmd, p ->
        val last = points.put(cmd,p)
        val dt = last?.let { p.t - it.t } ?: 0.0
        fun recent(key: String, seconds: Double) = points[key]?.takeIf { p.t - it.t <= seconds }?.v
        when (cmd) {
            "0105" -> {
                if (cold == null) cold = p
                if (p.v >= 85 && warm == null) warm = p
                if (p.v >= 101) hot = true
                if (hot && p.v <= 98) { cycles++; hot = false }
            }
            "0142" -> if ((recent("010C",3.0) ?: 0.0) >= 500) {
                volts.add(p.v)
                rangeMin = minOf(rangeMin,p.v)
                rangeMax = maxOf(rangeMax,p.v)
            }
            "0104" -> if (last != null && dt in 0.0..10.0) {
                loadTime += dt
                if (last.v >= 75) highLoad += dt
            }
            "010C" -> {
                peak = maxOf(peak,p.v)
                if (dt > 3) { previousRun = false; recoveryStart = null }
                if (p.v == 0.0 && previousRun) { drops++; previousRun = false }
                if (p.v >= 500) previousRun = true
                if (last == null || dt !in 0.0..3.0) return@enginePoints
                val rpm = (p.v + last.v) / 2
                revs += rpm * dt / 60
                if (rpm < 500) { recoveryStart = null; return@enginePoints }
                running += dt
                bands[when { rpm < 1000 -> 0; rpm < 2000 -> 1; rpm < 3000 -> 2; else -> 3 }] += dt
                val speed = recent("010D",3.0) ?: return@enginePoints
                if (speed == 0.0 && p.v in 500.0..1100.0) idle.add(p.v)
                if (speed == 0.0 && last.v >= 1100 && p.v < 1100) recoveryStart = p.t
                if (speed != 0.0) recoveryStart = null
                recoveryStart?.let {
                    if (p.v in 800.0..950.0) { recovery.add(p.t-it); recoveryStart = null }
                }
                if (speed >= 10 && rpm < 1200 && (recent("0104",3.0) ?: 0.0) >= 75) lug += dt
                if (speed >= 15 && gear >= 0 && p.t-gearAt < 2 &&
                    rpm / speed > settings.ratios[gear] * 1.12 &&
                    settings.ratios.none { abs(rpm / speed / it - 1) < 0.06 }) divergence += dt
                if (speed >= 10 && settings.ratios.size == 5) {
                    matchedGear(rpm,speed,settings.ratios)?.let { match ->
                        val index = match - 1
                        gears[index] += dt
                        if (gear != -1 && gear != index && p.t-gearAt <= 3) shifts++
                        gear = index
                        gearAt = p.t
                    }
                }
                val map = recent("010B",3.0) ?: return@enginePoints
                recent("0133",120.0)?.let { vacuum.add(vacuumAt(it,map)) }
                val temp = recent("010F",15.0) ?: return@enginePoints
                val rho = densityAt(map,temp)
                density.add(rho)
                val flow = spec?.massFlow(rho,rpm) ?: return@enginePoints
                recent("0110", 2.0)?.let { if (flow > 0) rawVolume.add(it / (10 * flow)) }
                val ve = settings.ve ?: return@enginePoints
                // Model at observed load, not a full-throttle dynamometer curve.
                if (settings.efficiency != null && speed >= 10 && rpm >= 1000 && map >= 50) {
                    val kw = flow * ve / 100 / spec.afr * 39000 * settings.efficiency / 100
                    val band = rpm.toInt() / 500 * 500
                    power.getOrPut(band) { Stats() }.add(kw)
                    torque.getOrPut(band) { Stats() }.add(kw * 9549.3 / rpm)
                }
                val bucket = when { speed == 0.0 -> 0; speed < 20 -> 1; speed < 40 -> 2; else -> 3 }
                fuel[bucket] += spec.litresPerSecond(flow,ve) * dt
                km[bucket] += speed * dt / 3600
                modelled += dt
                if (bucket == 0) stationary += dt
            }
        }
    }
    if (running == 0.0) return "Insufficient running RPM data."
    val total = file.parentFile?.listFiles()?.filter { spec != null && it.name.startsWith("Eon-") && isTrip(it.name) && it != file }
        .orEmpty().sumOf { it.revolutions() } + revs
    return buildString {
        appendLine("Experimental · estimates from recorded intervals")
        appendLine("Engine revolutions · ${revs.toLong()} trip" + if (spec != null) " / ${total.toLong()} across saved Eon trips" else "")
        if (spec != null) appendLine("Peak firing frequency · ${fmt(spec.firingHz(peak))} Hz")
        appendLine("Engine stops after running · $drops (includes intentional stops)")
        appendLine("RPM bands 500–999 / 1000–1999 / 2000–2999 / 3000+")
        appendLine(bands.joinToString(" / ") { fmt(it/60) } + " min")
        if (idle.count > 1) appendLine("Stationary idle · ${fmt(idle.mean)} rpm, SD ${fmt(idle.deviation)} rpm")
        if (recovery.count > 0) appendLine("Idle return to 800–950 · ${fmt(recovery.mean)} s mean")
        if (volts.count > 0) appendLine("Running ECU voltage · ${fmt(rangeMin)}–${fmt(rangeMax)} V, mean ${fmt(volts.mean)} V")
        if (density.count > 0) appendLine("Manifold density · ${fmt(density.mean)} kg/m³ mean")
        if (vacuum.count > 0) appendLine("Manifold vacuum · ${fmt(vacuum.mean)} kPa mean")
        if (cold != null) appendLine("Cooling drops from ≥101 to ≤98°C · $cycles")
        val start = cold
        val end = warm
        if (start != null && end != null && end.t > start.t)
            appendLine("Warm-up to 85°C · ${fmt((end.v-start.v)*60/(end.t-start.t))} °C/min")
        if (loadTime > 0) appendLine("≥75% load · ${fmt(highLoad)} s over ${fmt(loadTime)} s sampled")
        if (loadTime > running * 0.8) appendLine("Possible lugging · ${fmt(lug)} s")
        else appendLine("Load too sparse for reliable lugging detection")
        if (gears.sum() > 0) appendLine("Estimated gears 1–5 · ${gears.joinToString(" / ") { fmt(it) }} s · $shifts changes")
        if (gears.sum() > 0) appendLine("Ratio flare · ${fmt(divergence)} s (shifts or possible slip)")
        if (rawVolume.count > 0) appendLine("MAF-based estimated VE · ${fmt(rawVolume.mean)}%")
        if (settings.mass != null && settings.rolling != null)
            appendLine("Level rolling force · ${fmt(settings.mass * 9.80665 * settings.rolling)} N from inputs")
        val grade = gradeEstimate(file)
        if (grade.isNotEmpty()) appendLine(grade)
        if (modelled > 0) {
            appendLine("\nUncalibrated E20 model · VE ${settings.ve}% · ${fmt(modelled/running*100)}% coverage")
            appendLine("Fuel · ${fmt(fuel.sum())} L including ${fmt(fuel[0]*1000)} ml stopped")
            settings.correction?.let { k ->
                val adjusted = fuel.sum() * k
                appendLine("Tank-adjusted model · ${fmt(adjusted)} L across covered intervals")
                if (adjusted > 0 && km.sum() > 0) appendLine("Tank-adjusted economy · ${fmt(km.sum()/adjusted)} km/L")
                settings.price?.let { appendLine("Tank-adjusted cost · ₹${fmt(adjusted*it)}") }
            }
            settings.price?.let { if (stationary > 0) appendLine("Stopped · ₹${fmt(fuel[0]*it*60/stationary)}/min") }
            settings.co2?.let { appendLine("Tailpipe CO₂ · ${fmt(fuel.sum()*it)} kg") }
            if (power.isNotEmpty()) {
                appendLine("Modelled means at observed load ≥50 kPa · assumed 39 MJ/kg, efficiency ${settings.efficiency}%")
                for ((band, stats) in power)
                    appendLine("$band–${band+499} rpm · ${fmt(stats.mean)} kW · ${fmt(torque.getValue(band).mean)} Nm")
            }
            for (i in 1..3) if (fuel[i] > 0)
                appendLine(listOf("", "1–19", "20–39", "40+")[i] + " km/h · ${fmt(km[i]/fuel[i])} km/L")
        }
    }
}

// Speed-integrated 500 m windows. Discard windows that cross a GPS outage.
private fun gradeEstimate(file: File): String {
    val gps = File(file.parentFile, file.nameWithoutExtension + "-gps.csv")
    if (!gps.exists()) return ""
    var altitude: Double? = null
    var time = 0.0
    var distance = 0.0
    var lastSpeed = 0.0
    val grades = mutableListOf<Double>()
    gps.forEachLine { line ->
        val c = line.split(',')
        val t = c.getOrNull(1)?.toDoubleOrNull()?.div(1000) ?: return@forEachLine
        val v = c.getOrNull(4)?.toDoubleOrNull()?.div(3.6) ?: return@forEachLine
        val z = c.getOrNull(6)?.toDoubleOrNull() ?: return@forEachLine
        val accuracy = c.getOrNull(10)?.toDoubleOrNull() ?: return@forEachLine
        if (accuracy > 5 || !z.isFinite()) return@forEachLine
        if (altitude == null || t-time !in 0.0..3.0) {
            altitude = z
            distance = 0.0
        } else {
            distance += (t-time) * (lastSpeed+v) / 2
            if (distance >= 500) {
                grades += (z - requireNotNull(altitude)) * 100 / distance
                altitude = z
                distance = 0.0
            }
        }
        lastSpeed = v
        time = t
    }
    return if (grades.isEmpty()) "GPS grade unavailable · insufficient accurate elevation"
        else "GPS grade over 500 m · ${fmt(grades.min())} to ${fmt(grades.max())}% (approx.)"
}

// Speed integration uses measured elapsed time. A sparse interval contributes
// neither distance nor moving time, so show the coverage alongside totals.
internal fun tripSummary(file: File): List<Pair<String, String>> {
    var first: Double? = null
    var end = 0.0
    class SpeedTrack(val source: String, val limit: Double) {
        var distance = 0.0
        var moving = 0.0
        var covered = 0.0
        var peak = 0.0
        var last: Point? = null

        fun add(p: Point) {
            if (!p.v.isFinite() || p.v < 0.0) return
            peak = maxOf(peak, p.v)
            last?.let { prior ->
                val dt = p.t - prior.t
                if (dt <= 0.0) return
                if (dt <= limit) {
                    val speed = (prior.v + p.v) / 2
                    distance += distanceKm(prior.v,p.v,dt)
                    covered += dt
                    if (speed > 0) moving += dt
                }
            }
            last = p
        }
    }
    val obd = SpeedTrack("ECU", 10.0)
    val gps = SpeedTrack("GPS", 3.0)
    var rpm: Double? = null
    var coolant: Double? = null
    var voltage: Double? = null
    file.enginePoints({ obd.last = null }) { cmd, p ->
        if (first == null) first = p.t
        end = p.t
        when (cmd) {
            "010C" -> rpm = maxOf(rpm ?: p.v, p.v)
            "0105" -> coolant = maxOf(coolant ?: p.v, p.v)
            "0142" -> voltage = minOf(voltage ?: p.v, p.v)
            "010D" -> obd.add(p)
        }
    }
    val start = first ?: return emptyList()
    val route = File(file.parentFile, file.nameWithoutExtension + "-gps.csv")
    if (route.isFile) route.forEachLine { row ->
        val cells = row.split(',')
        val t = cells.getOrNull(1)?.toDoubleOrNull()?.div(1000) ?: return@forEachLine
        val speed = cells.getOrNull(4)?.toDoubleOrNull() ?: return@forEachLine
        val accuracy = cells.getOrNull(7)?.toDoubleOrNull() ?: return@forEachLine
        if (t in start..end && accuracy in 0.0..25.0) gps.add(Point(t, if (speed < 1.0) 0.0 else speed))
    }
    val track = if (gps.covered > obd.covered) gps else obd
    fun duration(s: Double) = "%d:%02d:%02d".format(s.toLong()/3600, s.toLong()/60%60, s.toLong()%60)
    val total = end - start
    return buildList {
        add("Duration" to duration(total))
        with(track) {
            if (covered > 0 && total > 0) {
                add("Speed source" to source)
                add("Speed coverage" to "${fmt(100 * covered / total)}%")
                add("Observed distance" to "${fmt(distance)} km")
                add("Moving time sampled" to duration(moving))
                add("Stopped time sampled" to duration((covered - moving).coerceAtLeast(0.0)))
                add("Sample average" to "${fmt(distance * 3600 / covered)} km/h")
            } else add("Distance" to "Insufficient samples")
            if (last != null) add("Peak speed" to "${fmt(peak)} km/h")
        }
        rpm?.let { add("Peak RPM" to fmt(it)) }
        coolant?.let { add("Peak coolant" to "${it.toInt()} °C") }
        voltage?.let { add("Lowest voltage" to "${fmt(it)} V") }
    }
}

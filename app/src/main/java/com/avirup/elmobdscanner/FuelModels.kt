package com.avirup.elmobdscanner

import java.io.File
import java.io.Writer

internal data class FuelConfig(
    val ve: Double = 80.0, val flow: Double? = null, val delay: Double = 0.0,
    val scale: Double = 0.8192, val airFactor: Double = 1.0, val injectionFactor: Double = 1.0
) {
    val status get() = "Speed-density " + (if (airFactor == 1.0) "uncorrected" else "corrected") +
        " · Injector " + when {
            flow == null -> "flow unset"
            injectionFactor == 1.0 -> "flow set"
            else -> "corrected"
        } + " · Experimental"
    fun encode() = listOf(ve, flow ?: "", delay, scale, airFactor, injectionFactor).joinToString("|")
    companion object {
        fun parse(text: String?): FuelConfig? {
            val parts = text?.split('|') ?: return null
            if (parts.size != 6) return null
            fun field(i: Int, min: Double, max: Double) =
                parts[i].toDoubleOrNull()?.takeIf { it in min..max }
            return FuelConfig(field(0,1.0,100.0) ?: return null,
                if (parts[1].isBlank()) null else field(1,1.0,2000.0) ?: return null,
                field(2,0.0,5.0) ?: return null, field(3,.0001,5.0) ?: return null,
                field(4,.1,10.0) ?: return null, field(5,.1,10.0) ?: return null)
        }
    }
}

internal val fuelOutputs = listOf(
    Measurement("fuel.model.rate", "FUEL", "Fuel rate", "L/h", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Air mass / AFR / fuel density or injector duty × total injector flow, corrected"),
    Measurement("fuel.model.instant", "FUEL", "Instant economy", "km/L", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Speed / rate while moving"),
    Measurement("fuel.model.average", "FUEL", "Average economy", "km/L", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Paired distance / paired litres"),
    Measurement("fuel.model.litres", "FUEL", "Fuel used", "L", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Integral of fuel rate"),
    Measurement("fuel.model.idle", "FUEL", "Idle fuel", "L", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Integral of fuel rate while stationary"),
    Measurement("fuel.model.seconds", "FUEL", "Coverage", "s", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Time with usable fuel rate"),
    Measurement("fuel.model.paired", "FUEL", "Paired coverage", "s", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Time with paired speed and fuel rate"),
    Measurement("fuel.model.pulse", "FUEL", "Candidate pulse", "ms", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Three matching injection words × configured time scale"),
    Measurement("fuel.model.opening", "FUEL", "Opening per injector", "s", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Integral of estimated injector duty"),
    Measurement("fuel.model.interval", "FUEL", "2102 interval", "s", 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, vehicles="Hyundai Eon",
        formula="Difference between consecutive pulse timestamps"),
).associateBy { it.label }

internal data class FuelStats(
    val time: Long = -1, val rate: Double? = null, val instant: Double? = null,
    val litres: Double? = null, val idle: Double? = null, val average: Double? = null,
    val seconds: Double = 0.0, val paired: Double = 0.0,
    val pulse: Double? = null, val opening: Double? = null, val interval: Double? = null
) {
    fun readings(source: String): List<Reading> = buildList {
        fun addValue(label: String, v: Double?) {
            val field = fuelOutputs.getValue(label)
            if (v != null) add(Reading(field.label, source, number(v), field.unit, "estimated"))
        }
        addValue("Fuel rate",rate)
        addValue("Instant economy",instant)
        addValue("Average economy",average)
        addValue("Fuel used",litres)
        addValue("Idle fuel",idle)
        addValue("Coverage",seconds)
        addValue("Paired coverage",paired)
        addValue("Candidate pulse",pulse)
        addValue("Opening per injector",opening)
        addValue("2102 interval",interval)
    }
}

private class FuelTotal(val injector: Boolean) {
    var stats = FuelStats()
    private var speed: Double? = null
    private var duty = 0.0
    private var distance = 0.0
    private var pairedLitres = 0.0
    fun gap() {
        stats = stats.copy(time = -1, rate = null, instant = null, pulse = null, interval = null)
    }
    fun speedGap() { speed = null }
    fun sample(t: Long, kph: Double?, rate: Double?, pulse: Double? = null, fraction: Double = 0.0) {
        val last = stats
        val elapsed = if (last.time >= 0) (t - last.time) / 1000.0 else null
        val dt = elapsed?.takeIf { it > 0 && it <= if (injector) 7.0 else 4.0 } ?: 0.0
        val amount = ((last.rate ?: 0.0) + (rate ?: 0.0)) * dt / 7200.0
        val oldSpeed = speed
        val paired = if (oldSpeed != null && kph != null) {
            distance += distanceKm(oldSpeed,kph,dt)
            pairedLitres += amount
            dt
        } else 0.0
        val covered = last.seconds + dt
        val hasFuel = rate != null && covered > 0
        stats = FuelStats(t, rate,
            if (kph != null && kph > 0 && rate != null && rate > 0) kph/rate else null,
            if (hasFuel) (last.litres ?: 0.0) + amount else null,
            if (hasFuel && last.paired + paired > 0) (last.idle ?: 0.0) +
                (if (oldSpeed == 0.0 && kph == 0.0) amount else 0.0) else null,
            if (pairedLitres > 0) distance / pairedLitres else null,
            covered, last.paired + paired, pulse,
            if (injector && covered > 0) (last.opening ?: 0.0) + (duty + fraction)*dt/2 else null,
            if (injector) elapsed else null)
        speed = kph
        duty = fraction
    }
}

// Only actual samples advance each integral. 2102 never gets repeated at the RPM rate.
internal class FuelEngine(val config: FuelConfig) {
    private val spec = Definitions.eon.engine!!
    private val air = FuelTotal(false)
    private val inj = FuelTotal(true)
    val density get() = air.stats
    val injection get() = inj.stats
    private val inputs = mutableMapOf<String,Pair<Long,Double>>()
    private var wordTime = -1L
    private var word = 0
    private var count = 0
    fun gap() {
        inputs.clear()
        count = 0
        air.gap()
        inj.gap()
    }
    fun accept(t: Long, cmd: String, source: String, signal: String, value: String, quality: String, deferCalculation: Boolean = false): String? {
        if (cmd == "2102" && (source == "Unknown" || (source == "7E8" && value.isEmpty()))) {
            count = 0
            inj.gap()
            return null
        }
        if (cmd in inputsWanted && quality != "cached") {
            val v = value.toDoubleOrNull()
            if (source != "7E8" || quality != "valid" || v == null || !v.isFinite() || when (cmd) {
                    "010C" -> v <= 0 || v > 9000
                    "010B" -> v !in 1.0..120.0
                    "010F" -> v !in -40.0..150.0
                    else -> v < 0
                }) {
                inputs.remove(cmd)
                when (cmd) {
                    "010C" -> gap()
                    "010D" -> { air.speedGap(); inj.speedGap() }
                    else -> air.gap()
                }
                return null
            }
        }
        if (source != "7E8") return null
        fun current(key: String, age: Long) = inputs[key]?.takeIf { t - it.first in 0..age }?.second
        val speed = current("010D", 3000)
        if (cmd == "2102" && quality == "unscaled" && signal.startsWith("Injection word ")) {
            val n = value.toIntOrNull() ?: run { inj.gap(); count = 0; return null }
            if (signal == "Injection word 1") {
                if (count in 1..2) inj.gap()
                wordTime = t
                word = n
                count = 0
            }
            if (wordTime != t || n != word || signal != "Injection word ${count+1}") {
                count = 0; inj.gap(); return null
            }
            if (++count != 3) return null
            val rpm = current("010C", 2000)
            val pulse = n * config.scale
            // Zero also occurs at idle. Treat it as unknown until fuel cut is independently confirmed.
            if (rpm == null || rpm <= 0 || rpm > 9000 || pulse <= config.delay || pulse > 40 || pulse*rpm > 120000) {
                inj.gap(); return null
            }
            val fraction = rpm * (pulse - config.delay) / 120000.0
            inj.sample(t,speed,config.flow?.let { fraction * spec.cylinders * it * .06 * config.injectionFactor },pulse,fraction)
            return "Injector"
        }
        if (quality != "valid" || cmd !in inputsWanted) return null
        val v = value.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        inputs[cmd] = t to v
        if (deferCalculation || (cmd != "010C" && cmd != "010B")) return null
        val rpm = current("010C",2000) ?: run { air.gap(); return null }
        if (rpm <= 0) { gap(); return null }
        val map = current("010B",3000) ?: run { air.gap(); return null }
        val iat = current("010F",60000) ?: run { air.gap(); return null }
        if (map !in 1.0..120.0 || iat !in -40.0..150.0 || rpm > 9000) return null
        val rho = densityAt(map,iat)
        air.sample(t,speed,spec.litresPerSecond(spec.massFlow(rho,rpm),config.ve) * 3600 * config.airFactor)
        return "Speed-density"
    }
    fun result(source: String) = if (source == "Injector") injection else density
    companion object {
        private val inputsWanted = setOf("010B","010C","010D","010F")
    }
}

// Recalculate older logs from original samples only, ignoring any previously computed values.
internal fun replayFuel(file: File, config: FuelConfig, out: Writer? = null): FuelEngine {
    val engine = FuelEngine(config)
    out?.write("elapsed_ms,model,rate_lph,instant_kml,average_kml,litres,idle_litres,covered_s,paired_s,pulse_ms,open_s_per_injector,interval_s,ve_pct,flow_cc_min,delay_ms,ms_per_count,air_factor,injection_factor\n")
    var start = -1L
    var last = -1L
    val gaps = scannerGaps(file)
    var i = 0
    // Recorded groups place MAP immediately before RPM. Look ahead one row
    // so replay performs the same single integration as the live writer.
    var pending: List<String>? = null
    fun consume(r: List<String>, defer: Boolean) {
        val t = r[2].toLongOrNull() ?: return
        if (start < 0) start = r[1].toLongOrNull() ?: t
        if (t < last) return
        while (i < gaps.size && gaps[i] <= t) { engine.gap(); i++ }
        if (last >= 0 && t-last > 8000) engine.gap()
        last = t
        if (r[4].startsWith("01") && r[4].length > 4 && r[9] != "valid") engine.gap()
        val model = engine.accept(t,r[4],r[5],r[6],r[7],r[9],defer) ?: return
        if (out != null) with(engine.result(model)) {
            out.write("${t-start},$model," + listOf(rate,instant,average,litres,idle,seconds,paired,pulse,opening,interval)
                .joinToString(",") { it?.let(::number).orEmpty() } + "," + config.encode().replace('|',',') + "\n")
        }
    }
    file.forEachLine { line ->
        if (!line.hasSamplePrefix()) return@forEachLine
        val row = line.split("\",\"", limit = 11)
        if (row.size != 11 || row[4] in calculated || row[4] == "FUEL") return@forEachLine
        pending?.let { prev ->
            consume(prev, prev[4] == "010B" && row[4] == "010C" &&
                prev[1] == row[1] && prev[2] == row[2])
        }
        pending = row
    }
    pending?.let { consume(it, false) }
    return engine
}

// Configuration is written before the first request. Old logs used six separate rows.
internal fun recordedFuelConfig(file: File): FuelConfig? {
    val values = mutableMapOf<String,String>()
    file.bufferedReader().use { reader ->
        repeat(256) {
            val line = reader.readLine() ?: return null
            if (!line.hasSamplePrefix()) return@repeat
            val row = line.split("\",\"",limit = 11)
            if (row.size != 11 || row[9] == "cached") return@repeat
            if (row[4] != "FUEL" || row[9] != "configuration") return null
            if (row[6] == "Model settings") return FuelConfig.parse(row[7])
            values[row[5]+"/"+row[6]] = row[7]
            if (values.size == 6) {
                val keys = listOf("Speed-density/VE percent","Injector/Flow per injector",
                    "Injector/Delay","Injector/Pulse scale","Speed-density/Correction","Injector/Correction")
                return FuelConfig.parse(keys.map { values[it] ?: return null }.joinToString("|"))
            }
        }
    }
    return null
}

internal fun scannerGaps(file: File): List<Long> {
    val markers = File(file.parentFile?.parentFile,"diagnostic-reports/${file.nameWithoutExtension}-events.csv")
    return if (markers.isFile) markers.readLines().filter { it.endsWith("\"Scanner gap\"") || it.endsWith("Scanner gap") }
        .mapNotNull { it.split(',').getOrNull(1)?.toLongOrNull() }.sorted() else emptyList()
}

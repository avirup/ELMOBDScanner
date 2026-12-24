package com.avirup.elmobdscanner

import java.io.File
import java.io.Writer

// The driver's own settings for the air-based estimate. The engine values come from the vehicle profile.
internal data class FuelConfig(val ve: Double = 80.0, val airFactor: Double = 1.0) {
    val status get() = "Speed-density " + (if (airFactor == 1.0) "uncorrected" else "corrected") + " · Experimental"
    fun encode() = "$ve|$airFactor"
    companion object {
        // Settings saved before Alpha 30H3 have six parts. The other four belonged to a removed model.
        fun parse(text: String?): FuelConfig? {
            val parts = text?.split('|') ?: return null
            if (parts.size != 2 && parts.size != 6) return null
            fun field(i: Int, min: Double, max: Double) = parts[i].toDoubleOrNull()?.takeIf { it in min..max }
            return FuelConfig(field(0,1.0,100.0) ?: return null,field(if (parts.size == 6) 4 else 1,.1,10.0) ?: return null)
        }
    }
}

private fun fuelOutput(id: String, label: String, unit: String, formula: String) =
    Measurement("fuel.model.$id", "FUEL", label, unit, 0, 3000,
        confidence=Confidence.Experimental, origin=Origin.Calculated, formula=formula)

internal val fuelOutputs = listOf(
    fuelOutput("rate", "Fuel rate", "L/h", "Air mass / air-fuel ratio / fuel density, corrected"),
    fuelOutput("instant", "Instant economy", "km/L", "Speed / rate while moving"),
    fuelOutput("average", "Average economy", "km/L", "Paired distance / paired litres"),
    fuelOutput("litres", "Fuel used", "L", "Integral of fuel rate"),
    fuelOutput("idle", "Idle fuel", "L", "Integral of fuel rate while stationary"),
    fuelOutput("seconds", "Coverage", "s", "Time with usable fuel rate"),
    fuelOutput("paired", "Paired coverage", "s", "Time with paired speed and fuel rate"),
).associateBy { it.label }

internal data class FuelStats(
    val time: Long = -1, val rate: Double? = null, val instant: Double? = null,
    val litres: Double? = null, val idle: Double? = null, val average: Double? = null,
    val seconds: Double = 0.0, val paired: Double = 0.0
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
    }
}

private class FuelTotal {
    var stats = FuelStats()
    private var speed: Double? = null
    private var distance = 0.0
    private var pairedLitres = 0.0
    fun gap() { stats = stats.copy(time = -1, rate = null, instant = null) }
    fun speedGap() { speed = null }
    fun sample(t: Long, kph: Double?, rate: Double) {
        val last = stats
        val elapsed = if (last.time >= 0) (t - last.time) / 1000.0 else 0.0
        val dt = elapsed.takeIf { it > 0 && it <= 4.0 } ?: 0.0
        val amount = ((last.rate ?: 0.0) + rate) * dt / 7200.0
        val oldSpeed = speed
        val paired = if (oldSpeed != null && kph != null) {
            distance += distanceKm(oldSpeed,kph,dt)
            pairedLitres += amount
            dt
        } else 0.0
        val covered = last.seconds + dt
        stats = FuelStats(t, rate,
            if (kph != null && kph > 0 && rate > 0) kph/rate else null,
            if (covered > 0) (last.litres ?: 0.0) + amount else null,
            if (covered > 0 && last.paired + paired > 0) (last.idle ?: 0.0) +
                (if (oldSpeed == 0.0 && kph == 0.0) amount else 0.0) else null,
            if (pairedLitres > 0) distance / pairedLitres else null,
            covered, last.paired + paired)
        speed = kph
    }
}

// Only actual samples advance the integral. Every input must come from the same ECU.
internal class FuelEngine(val config: FuelConfig, val spec: EngineSpec) {
    private val air = FuelTotal()
    val stats get() = air.stats
    private val inputs = mutableMapOf<String,Pair<Long,Double>>()
    private var owner: String? = null
    fun gap() {
        inputs.clear()
        air.gap()
    }
    // True when this reading produced a new estimate.
    fun accept(t: Long, cmd: String, source: String, value: String, quality: String, deferCalculation: Boolean = false): Boolean {
        if (cmd !in inputsWanted || quality == "cached") return false
        if (quality == "valid" && owner == null) owner = source
        if (quality == "valid" && source != owner) return false
        val v = value.toDoubleOrNull()
        if (quality != "valid" || v == null || !v.isFinite() || when (cmd) {
                "010C" -> v <= 0 || v > 9000
                "010B" -> v !in 1.0..255.0
                "010F" -> v !in -40.0..150.0
                else -> v < 0
            }) {
            inputs.remove(cmd)
            when (cmd) {
                "010C" -> gap()
                "010D" -> air.speedGap()
                else -> air.gap()
            }
            return false
        }
        fun current(key: String, age: Long) = inputs[key]?.takeIf { t - it.first in 0..age }?.second
        inputs[cmd] = t to v
        if (deferCalculation || (cmd != "010C" && cmd != "010B")) return false
        val rpm = current("010C",2000)
        val map = current("010B",3000)
        val iat = current("010F",60000)
        if (rpm == null || map == null || iat == null) { air.gap(); return false }
        air.sample(t,current("010D",3000),
            spec.litresPerSecond(spec.massFlow(densityAt(map,iat),rpm),config.ve) * 3600 * config.airFactor)
        return true
    }
    companion object {
        const val SOURCE = "Speed-density"
        private val inputsWanted = setOf("010B","010C","010D","010F")
    }
}

// Recalculate a recording from its original samples only, ignoring any previously computed values.
internal fun replayFuel(file: File, config: FuelConfig, spec: EngineSpec, out: Writer? = null): FuelEngine {
    val engine = FuelEngine(config,spec)
    val settings = listOf(config.ve,config.airFactor,spec.cc,spec.cylinders,spec.afr,spec.kgPerLitre).joinToString(",")
    out?.write("elapsed_ms,model,rate_lph,instant_kml,average_kml,litres,idle_litres,covered_s,paired_s,ve_pct,air_factor,engine_cc,cylinders,air_fuel_ratio,fuel_kg_per_litre\n")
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
        if (!engine.accept(t,r[4],r[5],r[7],r[9],defer) || out == null) return
        with(engine.stats) {
            out.write("${t-start},${FuelEngine.SOURCE}," + listOf(rate,instant,average,litres,idle,seconds,paired)
                .joinToString(",") { it?.let(::number).orEmpty() } + ",$settings\n")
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

internal class RecordedFuel(val config: FuelConfig, val spec: EngineSpec)

// Settings are written before the first request.
internal fun recordedFuel(file: File): RecordedFuel? {
    val values = mutableMapOf<String,String>()
    file.bufferedReader().use { reader ->
        repeat(256) {
            val line = reader.readLine() ?: return null
            if (!line.hasSamplePrefix()) return@repeat
            val row = line.split("\",\"",limit = 11)
            if (row.size != 11 || row[9] == "cached") return@repeat
            if (row[4] != "FUEL" || row[9] != "configuration") return null
            values[row[6]] = row[7]
            val config = FuelConfig.parse(values["Model settings"])
            val spec = EngineSpec.parse(values["Engine details"])
            if (config != null && spec != null) return RecordedFuel(config,spec)
        }
    }
    return null
}

internal fun scannerGaps(file: File): List<Long> {
    val markers = File(file.parentFile?.parentFile,"$REPORTS/${file.nameWithoutExtension}-events.csv")
    return if (markers.isFile) markers.readLines().filter { it.endsWith("\"Scanner gap\"") || it.endsWith("Scanner gap") }
        .mapNotNull { it.split(',').getOrNull(1)?.toLongOrNull() }.sorted() else emptyList()
}

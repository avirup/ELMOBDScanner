package com.avirup.elmobdscanner

internal enum class DashStyle(val title: String, val accent: Long) {
    Digital("Modern Digital", 0xFF64EACB),
    Sport("Motorsport", 0xFFFFB633),
    Classic("OEM Classic", 0xFF56D7FF)
}

internal enum class Instrument(val title: String) {
    Number("Number"), Dial("Analogue dial"), Strip("Segmented bar"), Trend("Trend")
}

internal enum class Metric(private val fallback: String, val command: String, private val fallbackUnit: String = "",
                           val low: Int = 0, val high: Int = 100, val decimals: Int = 0) {
    Speed("Speed", "010D", "km/h", high = 180),
    Rpm("Engine speed", "010C", "rpm", high = 7000),
    Coolant("Coolant", "0105", "°C", high = 120),
    Voltage("ECU voltage", "0142", "V", 8, 16, 2),
    Map("MAP", "010B", "kPa", high = 110),
    Load("Engine load", "0104", "%"),
    Throttle("Throttle", "0111", "%"),
    Air("Intake air", "010F", "°C", -20, 100),
    Trim("STFT", "0106", "%", -30, 30, 1),
    Oxygen("Oxygen B1S1", "0114", "V", high = 1, decimals = 3),
    Timing("Timing", "010E", "°", -20, 60, 1),
    Adapter("Adapter", "ATRV", "V", 8, 16, 1),
    Runtime("Engine time", "011F", "s", high = 7200),
    Absolute("Absolute load", "0143", "%"),
    Relative("Relative throttle", "0145", "%"),
    Flags("2104 b4", "2104"),
    Ac("AC · inferred", "2104"), Fan("Fan · inferred", "2104"),
    AcTime("AC time · inferred", ""), FanTime("Fan time · inferred", ""),
    AcDuty("AC duty · inferred", ""), FanDuty("Fan duty · inferred", ""),
    AirRate("SD fuel", "", "L/h"), AirNow("SD economy", "", "km/L"), AirAvg("SD average", "", "km/L"),
    AirUsed("SD used", "", "L"), AirIdle("SD idle", "", "L"),
    InjRate("Inj fuel", "", "L/h"), InjNow("Inj economy", "", "km/L"), InjAvg("Inj average", "", "km/L"),
    InjUsed("Inj used", "", "L"), InjIdle("Inj idle", "", "L"), Pulse("Pulse candidate", "", "ms"),
    Rate("Fuel rate", "015E", "L/h", high=30, decimals=2),
    Economy("Instant mileage", "ECON", "km/L", high=50, decimals=1),
    Average("Trip mileage", "AVG", "km/L", high=50, decimals=1),
    Used("Fuel used", "USED", "L", high=60, decimals=3),
    Vacuum("Manifold vacuum", "VAC", "kPa", -100, 110, 1),
    Distance("Trip distance", "DIST", "km", 0, 500, 2),
    Gear("Gear", "GEAR"), Vehicle("Vehicle", ""), Clock("Time", ""), Duration("Recording", "");

    // Keep legacy enum names so loading an old tile never resets its layout.
    val label get() = outputs[command]?.shortName ?: fallback
    val unit get() = outputs[command]?.unit ?: fallbackUnit
    val numeric get() = command in outputs && this != Gear
    val dependencies get() = outputs[command]?.dependencies.orEmpty()

    fun confidence(calibrated: Boolean) = when (this) {
        Vehicle, Clock, Duration -> Confidence.ValidatedCalculation
        Gear -> if (calibrated) Confidence.ValidatedCalculation else Confidence.Experimental
        Flags -> Confidence.Raw
        in Ac..Pulse -> Confidence.Experimental
        else -> outputs[command]?.confidence ?: Confidence.Unsupported
    }

    @JvmOverloads fun available(targets: List<Int>, calibrated: Boolean, offline: Boolean = targets.isEmpty()) =
        confidence(calibrated).displayable && dependencies.all {
            it == "ATRV" || offline || it.drop(2).toInt(16) in targets
        }
}

internal data class Tile(val metric: Metric, val kind: Instrument, val x: Int, val y: Int,
                         val w: Int, val h: Int, val tint: Int = 0) {
    fun intersects(other: Tile) = x < other.x + other.w && x + w > other.x &&
        y < other.y + other.h && y + h > other.y

    fun encode() = listOf(metric.name, kind.name, x, y, w, h, tint).joinToString(",")
}

internal class DashGrid(val wide: Boolean) {
    val cols = if (wide) 24 else 12
    val rows = if (wide) 12 else 24

    fun fits(tile: Tile, layout: List<Tile>, ignore: Int = -1) =
        tile.w in 3..cols && tile.h in 2..rows && tile.x in 0..cols - tile.w &&
            tile.y in 0..rows - tile.h && tile.tint in 0..3 &&
            layout.indices.none { it != ignore && layout[it].intersects(tile) }

    fun space(layout: List<Tile>): Tile? {
        for (y in 0..rows-2) for (x in 0..cols-3) {
            val tile = Tile(Metric.Voltage, Instrument.Number, x, y, 3, 2)
            if (fits(tile, layout)) return tile
        }
        return null
    }

    fun change(layout: List<Tile>, index: Int, tile: Tile): List<Tile>? {
        val next = layout.toMutableList()
        if (!fits(tile, layout, index)) {
            val old = layout[index]
            val swap = layout.indices.firstOrNull { it != index && layout[it].intersects(tile) } ?: return null
            val target = layout[swap]
            if (tile.w != old.w || tile.h != old.h || target.w != old.w || target.h != old.h) return null
            next[index] = old.copy(x = target.x, y = target.y)
            next[swap] = target.copy(x = old.x, y = old.y)
        } else next[index] = tile
        return next
    }

    fun decode(saved: String?, style: DashStyle): List<Tile> = runCatching {
        if (saved == null) return preset(style)
        val layout = mutableListOf<Tile>()
        for (line in saved.split(';')) {
            val f = line.split(',')
            val tile = Tile(Metric.valueOf(f[0]), Instrument.valueOf(f[1]),
                f[2].toInt(), f[3].toInt(), f[4].toInt(), f[5].toInt(), f[6].toInt())
            require(fits(tile, layout))
            layout.add(tile)
        }
        layout.toList()
    }.getOrElse { preset(style) }

    fun preset(style: DashStyle): List<Tile> = buildList {
        val classic = style == DashStyle.Classic
        val sport = style == DashStyle.Sport
        fun put(m: Metric, x: Int, y: Int, w: Int, h: Int, kind: Instrument = Instrument.Number) {
            add(Tile(m, kind, x, y, w, h))
        }
        if (wide) {
            if (classic) {
                put(Metric.Rpm, 0, 0, 9, 9, Instrument.Dial)
                put(Metric.Speed, 15, 0, 9, 9, Instrument.Dial)
                put(Metric.Gear, 9, 0, 6, 5)
                put(Metric.Map, 9, 5, 6, 4)
            } else {
                put(Metric.Rpm, 0, 0, 24, 3, Instrument.Strip)
                put(Metric.Speed, 7, 3, 10, 6)
                put(Metric.Load, 0, 3, 7, 6, if (sport) Instrument.Trend else Instrument.Number)
                put(Metric.Gear, 17, 3, 7, 6)
            }
        } else {
            put(Metric.Speed, 0, if (sport) 4 else 0, 12, if (classic) 12 else 9,
                if (classic) Instrument.Dial else Instrument.Number)
            if (classic) {
                put(Metric.Rpm, 0, 12, 7, 6, Instrument.Dial)
                put(Metric.Gear, 7, 12, 5, 3)
                put(Metric.Map, 7, 15, 5, 3)
            } else {
                put(Metric.Rpm, 0, if (sport) 0 else 9, 12, 4, Instrument.Strip)
                if (sport) {
                    put(Metric.Load, 0, 13, 4, 5, Instrument.Trend)
                    put(Metric.Gear, 4, 13, 4, 5)
                    put(Metric.Map, 8, 13, 4, 5, Instrument.Trend)
                } else {
                    put(Metric.Gear, 0, 13, 5, 5)
                    put(Metric.Load, 5, 13, 7, 5, Instrument.Strip)
                }
            }
        }
        val third = when {
            classic -> Metric.Load
            sport && !wide -> Metric.Air
            else -> Metric.Map
        }
        listOf(Metric.Coolant, Metric.Voltage, third, Metric.Throttle).forEachIndexed { i, m ->
            put(m, (i * 6) % cols, rows - (if (wide) 3 else 6) + (i * 6 / cols) * 3, 6, 3)
        }
    }
}

internal fun parseRatios(text: String): List<Double>? {
    val values = text.split(',').map { it.trim().toDoubleOrNull() ?: return null }
    return values.takeIf { it.size in 2..8 && it.all { n -> n in 10.0..300.0 } &&
        it.zipWithNext().all { (a,b) -> a > b * 1.13 } }
}

internal fun matchedGear(rpm: Double, speed: Double, ratios: List<Double>): Int? {
    if (speed < 10 || rpm < 1000) return null
    val index = ratios.indexOfFirst { kotlin.math.abs(rpm / speed / it - 1) <= .06 }
    return (index + 1).takeIf { index >= 0 }
}

package com.avirup.elmobd.recording

import com.avirup.elmobd.vehicles.FuelModel

internal class FuelTotal {
    var covered = 0L
        private set
    var litres = 0.0
        private set
    var paired = 0L
        private set
    var km = 0.0
        private set
    private var matchedLitres = 0.0
    val economy get() = if (matchedLitres > 0) km / matchedLitres else null

    fun add(ms: Long, rate: Double, speed: Double?) {
        val used = ms * rate / 3600000
        covered += ms
        litres += used
        if (speed != null) {
            paired += ms
            km += ms * speed / 3600000
            matchedLitres += used
        }
    }
}

private enum class Input(val field: String, val unit: String, val age: Long) {
    Rate("fuel.rate", "L/h", 6000),
    Speed("vehicle.speed", "km/h", 2000),
    Rpm("engine.rpm", "rpm", 2000),
    Pressure("intake.map", "kPa", 3000),
    Temperature("intake.temperature", "°C", 30000)
}

// Integrate only intervals bounded by fuel readings (RPM for the model).
internal class TripFuel(signals: List<Signal>, main: String?, private val model: FuelModel?,
                        private val output: ((Long, String, Double?, Double?) -> Unit)? = null) {
    val reported = FuelTotal()
    val estimated = FuelTotal()
    private val inputs = buildMap<Long, Input> {
        val candidates = signals.filter { it.confirmed && it.standard && it.numeric }
        val ecu = main ?: candidates.filter { it.field == "fuel.rate" || it.field == "engine.rpm" }
            .map { it.ecu }.distinct().singleOrNull()
        for (input in Input.entries) {
            if (model == null && input != Input.Speed && input != Input.Rate) continue
            val signal = candidates.singleOrNull {
                it.ecu == ecu && it.field == input.field && it.unit == input.unit
            } ?: continue
            for (part in signal.parts) put(part, input)
        }
    }
    val channels get() = if (Input.Rate in inputs.values || Input.Rpm in inputs.values) inputs.keys.toList() else emptyList()
    private val latest = mutableMapOf<Input, ReadingRow>()
    private var connection: Long? = null
    private var previousRate: Point? = null
    private var previousEstimate: Point? = null
    private data class Point(val time: Long, val rate: Double, val speed: Double?)

    fun add(row: ReadingRow) {
        val input = inputs[row.channel] ?: return
        if (row.gap || connection != row.connection) {
            latest.clear()
            previousRate = null
            previousEstimate = null
            connection = row.connection
        }
        val old = latest.put(input, row)
        if (old != null && row.time - old.time !in 0..input.age || row.value == null) {
            when (input) {
                Input.Rate -> previousRate = null
                Input.Speed -> {
                    previousRate = previousRate?.copy(speed = null)
                    previousEstimate = previousEstimate?.copy(speed = null)
                }
                else -> previousEstimate = null
            }
        }
        fun value(key: Input) = latest[key]?.takeIf { row.time - it.time in 0..key.age }?.value
        fun integrate(total: FuelTotal, before: Point?, rate: Double?): Point? {
            output?.invoke(row.time, if (input == Input.Rate) "ecu" else "estimate", rate, value(Input.Speed))
            if (rate == null || !rate.isFinite() || rate < 0) return null
            val speed = value(Input.Speed)
            if (before != null && row.time > before.time) {
                val average = if (speed != null && before.speed != null) (speed + before.speed) / 2 else null
                total.add(row.time - before.time, (rate + before.rate) / 2, average)
            }
            return Point(row.time, rate, speed)
        }
        if (input == Input.Rate) previousRate = integrate(reported, previousRate, row.value)
        if (input == Input.Rpm && model != null) {
            val rpm = row.value
            val pressure = value(Input.Pressure)
            val temperature = value(Input.Temperature)
            val rate = if (rpm != null && pressure != null && temperature != null)
                model.litresPerHour(rpm, pressure, temperature) else null
            previousEstimate = integrate(estimated, previousEstimate, rate)
        }
    }
}

internal fun TripHistory.fuel(trip: Journey, signals: List<Signal>, model: FuelModel?,
                              output: ((Long, String, Double?, Double?) -> Unit)? = null): TripFuel {
    val fuel = TripFuel(signals, trip.main, model, output)
    val parts = fuel.channels
    if (parts.isNotEmpty()) channelRows(trip, parts) {
        if (it.time <= trip.duration) fuel.add(it)
    }
    return fuel
}

internal data class CalibrationTrip(val trip: Journey, val km: Double, val litres: Double, val paired: Long)

internal enum class CalibrationIssue { NoSelection, Incomplete, Coverage, Distance, NoFuel, Range }

internal val CalibrationTrip.issue: CalibrationIssue? get() = when {
    !trip.reason.complete || trip.gaps != 0L -> CalibrationIssue.Incomplete
    trip.duration <= 0 || paired < trip.duration * 0.95 -> CalibrationIssue.Coverage
    else -> null
}

internal fun com.avirup.elmobd.vehicles.Tank.calibrationIssue(rows: List<CalibrationTrip>): CalibrationIssue? {
    if (rows.isEmpty()) return CalibrationIssue.NoSelection
    rows.firstNotNullOfOrNull { it.issue }?.let { return it }
    if (rows.sumOf { it.km } / distance !in 0.95..1.05) return CalibrationIssue.Distance
    val estimated = rows.sumOf { it.litres }
    if (estimated <= 0) return CalibrationIssue.NoFuel
    return if (litres / estimated in 0.1..10.0) null else CalibrationIssue.Range
}

internal fun com.avirup.elmobd.vehicles.Tank.correctionFor(rows: List<CalibrationTrip>): Double? =
    if (calibrationIssue(rows) == null) litres / rows.sumOf { it.litres } else null

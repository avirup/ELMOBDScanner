package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.engine.ENGINE_SPEED
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.GENERAL_RPM_TOP
import com.avirup.elmobd.engine.ROAD_SPEED

// A short label and a general scale for the values that people put on a dashboard. For display only. Names, units and
// formulas stay in the measurement.
internal class TileValue(val label: String, val low: Double, val high: Double)

private val common = mapOf(
    ROAD_SPEED to TileValue("Speed", 0.0, 180.0),
    ENGINE_SPEED to TileValue("Engine speed", 0.0, GENERAL_RPM_TOP),
    "engine.coolant" to TileValue("Coolant", 0.0, 120.0),
    "engine.oilTemperature" to TileValue("Oil", 0.0, 150.0),
    "electrical.ecuVoltage" to TileValue("ECU voltage", 8.0, 16.0),
    "intake.map" to TileValue("MAP", 0.0, 110.0),
    "intake.maf" to TileValue("Air flow", 0.0, 200.0),
    "engine.load" to TileValue("Engine load", 0.0, 100.0),
    "engine.absoluteLoad" to TileValue("Absolute load", 0.0, 100.0),
    "intake.throttle" to TileValue("Throttle", 0.0, 100.0),
    "intake.relativeThrottle" to TileValue("Rel. throttle", 0.0, 100.0),
    "driver.pedalD" to TileValue("Pedal", 0.0, 100.0),
    "intake.temperature" to TileValue("Intake air", -20.0, 100.0),
    "fuel.stft1" to TileValue("STFT", -30.0, 30.0),
    "fuel.ltft1" to TileValue("LTFT", -30.0, 30.0),
    "fuel.stft2" to TileValue("STFT 2", -30.0, 30.0),
    "fuel.ltft2" to TileValue("LTFT 2", -30.0, 30.0),
    "emissions.oxygen1" to TileValue("Oxygen B1S1", 0.0, 1.0),
    "ignition.advance" to TileValue("Timing", -20.0, 60.0),
    "engine.torque" to TileValue("Torque", 0.0, 100.0),
    "environment.ambient" to TileValue("Outside air", -20.0, 50.0),
    "engine.runtime" to TileValue("Engine time", 0.0, 7200.0),
    "fuel.rate" to TileValue("Fuel rate", 0.0, 30.0)
)

internal fun shortLabel(id: String, measurement: Measurement?) =
    common[id]?.label ?: if (id == GEAR) "Gear" else measurement?.name ?: id.substringAfterLast('.')

// Everything the formula can give, for a value without a general scale.
internal fun generalScale(id: String, measurement: Measurement?): ClosedFloatingPointRange<Double> {
    common[id]?.let { return it.low..it.high }
    if (measurement?.unit == null) return 0.0..100.0
    val highest = (1L shl measurement.width) - 1
    val lowest = if (measurement.signed) -(1L shl (measurement.width - 1)) else 0L
    val ends = listOf(lowest, lowest + highest).map { it * measurement.factor / measurement.divisor + measurement.offset }
    return ends.min()..ends.max()
}

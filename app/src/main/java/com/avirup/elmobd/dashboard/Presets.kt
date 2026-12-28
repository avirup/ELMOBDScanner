package com.avirup.elmobd.dashboard

import com.avirup.elmobd.engine.ENGINE_SPEED
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.ROAD_SPEED

private const val LOAD = "engine.load"
private const val PRESSURE = "intake.map"
private const val COOLANT = "engine.coolant"
private const val VOLTAGE = "electrical.ecuVoltage"
private const val THROTTLE = "intake.throttle"
private const val INTAKE_AIR = "intake.temperature"

// The layouts of the old app (R20). They fill the whole grid.
fun preset(style: DashStyle, wide: Boolean): List<Tile> = buildList {
    fun put(id: String, x: Int, y: Int, w: Int, h: Int, face: Face = Face.Number) = add(Tile(id, face, x, y, w, h))
    when {
        style == DashStyle.Classic && wide -> {
            put(ENGINE_SPEED, 0, 0, 9, 9, Face.Dial)
            put(ROAD_SPEED, 15, 0, 9, 9, Face.Dial)
            put(GEAR, 9, 0, 6, 5)
            put(PRESSURE, 9, 5, 6, 4)
        }
        style == DashStyle.Classic -> {
            put(ROAD_SPEED, 0, 0, 12, 12, Face.Dial)
            put(ENGINE_SPEED, 0, 12, 7, 6, Face.Dial)
            put(GEAR, 7, 12, 5, 3)
            put(PRESSURE, 7, 15, 5, 3)
        }
        wide -> {
            put(ENGINE_SPEED, 0, 0, 24, 3, Face.Bar)
            put(ROAD_SPEED, 7, 3, 10, 6)
            put(LOAD, 0, 3, 7, 6, if (style == DashStyle.Sport) Face.Trend else Face.Number)
            put(GEAR, 17, 3, 7, 6)
        }
        style == DashStyle.Sport -> {
            put(ENGINE_SPEED, 0, 0, 12, 4, Face.Bar)
            put(ROAD_SPEED, 0, 4, 12, 9)
            put(LOAD, 0, 13, 4, 5, Face.Trend)
            put(GEAR, 4, 13, 4, 5)
            put(PRESSURE, 8, 13, 4, 5, Face.Trend)
        }
        else -> {
            put(ROAD_SPEED, 0, 0, 12, 9)
            put(ENGINE_SPEED, 0, 9, 12, 4, Face.Bar)
            put(GEAR, 0, 13, 5, 5)
            put(LOAD, 5, 13, 7, 5, Face.Bar)
        }
    }
    val third = if (style == DashStyle.Classic) LOAD else if (style == DashStyle.Sport && !wide) INTAKE_AIR else PRESSURE
    for ((i, id) in listOf(COOLANT, VOLTAGE, third, THROTTLE).withIndex())
        if (wide) put(id, i * 6, 9, 6, 3) else put(id, i % 2 * 6, 18 + i / 2 * 3, 6, 3)
}

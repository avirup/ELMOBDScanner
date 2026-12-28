package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.VehicleFile

// One value of one ECU, or of the main ECU when "ecu" is null. It names no car, so a screen can keep its choice
// when the car changes.
data class ValueKey(val ecu: String?, val id: String)

// Values that the app itself works with.
const val ENGINE_SPEED = "engine.rpm"
const val ROAD_SPEED = "vehicle.speed"
const val GEAR = "transmission.gear"

// The vehicle file in use. The app never selects one silently, so "noticeDue" stays true until noticeShown receives this selection.
data class SelectedFile(val file: VehicleFile, val byApp: Boolean, val noticeDue: Boolean)

// What the driver decided about one car. Null means undecided. "No file" is a decision too.
internal data class Choices(val file: FileChoice? = null, val mainEcu: String? = null) {
    data class FileChoice(val file: VehicleFile?)
    fun or(saved: Choices?) = Choices(file ?: saved?.file, mainEcu ?: saved?.mainEcu)
}

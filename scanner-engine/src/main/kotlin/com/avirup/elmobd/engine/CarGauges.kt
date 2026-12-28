package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.GaugeLimits
import com.avirup.elmobd.vehicles.Tuning
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.math.ceil

// The top of the engine speed scale of a car whose limits nobody knows. For display only.
const val GENERAL_RPM_TOP = 7000.0
// The scale of every car ends this far above its red line, unless a maximum is given.
const val RED_ZONE_RPM = 1000.0

// The driver's own limits for this car, or those of its vehicle file. What is unknown stays null, and no red zone is
// ever made up.
fun gaugeLimits(id: String, tuning: Tuning, file: VehicleFile?): GaugeLimits {
    val known = tuning.limits[id] ?: file?.gauges?.get(id) ?: GaugeLimits()
    return if (id == ENGINE_SPEED && known.high == null) known.copy(high = known.redFrom?.plus(RED_ZONE_RPM) ?: tuning.rpmTop) else known
}

// The next 1,000 above what the engine really reached, or null when the general scale is enough. Two readings must
// agree, because one can be a damaged reply.
internal fun grownTop(latest: List<Double>, now: Double?): Double? {
    if (latest.size < 2) return null
    val reached = latest.takeLast(2).min()
    return if (reached > (now ?: GENERAL_RPM_TOP) && reached < 20_000) ceil(reached / 1000) * 1000 else null
}

package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// What is known about one car model. It is a starting point, and the car's own answers replace it.
// Only VehicleFileReader makes one, so its content has been checked.
class VehicleFile internal constructor(
    val id: String, val version: Int, val name: String, val source: String, val licence: String,
    val covers: Cover?, val vehicle: VehicleDetails?,
    // Null when nobody has read such a car yet. There are no ECUs then either.
    val protocol: Protocol?, val ecus: List<VehicleEcu>
)

// For choosing a file. It never allows a request.
class Cover internal constructor(val make: String, val model: String, val years: IntRange?, val engine: String?)

@Serializable
class VehicleDetails internal constructor(val energy: Energy? = null, val engineCc: Int? = null, val cylinders: Int? = null)

@Serializable
enum class Energy {
    @SerialName("petrol") Petrol, @SerialName("diesel") Diesel, @SerialName("cng") Cng, @SerialName("lpg") Lpg,
    @SerialName("hybrid") Hybrid, @SerialName("electric") Electric
}

// "supports" lists standard readings by PID. Their formulas belong to the app.
class VehicleEcu internal constructor(
    val address: String, val name: String?, val calibrations: Set<String>,
    val supports: Set<Int>, val reads: List<VehicleRead>
)

// A request that only this kind of car answers. "confirmed" holds the values that were compared with a known
// one on a real car.
class VehicleRead internal constructor(val request: RequestItem, val layout: Measurement.Layout, val confirmed: Set<String>)

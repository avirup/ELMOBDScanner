package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.vehicles.FuelModel
import com.avirup.elmobd.core.Measurement

data class TripHeader(val id: String, val carId: String?, val name: String, val started: Long, val mainEcu: String? = null, val fuelModel: FuelModel? = null)

data class TripChannel(val ecu: String, val protocol: String, val request: String, val field: Measurement,
                       val confirmed: Boolean, val fileId: String?, val version: Int?, val source: String)

// The database keeps the code, so a code never changes its meaning.
enum class TripOutcome(val code: Int) { Value(0), Unavailable(1), NoAnswer(2), Refused(3), Invalid(4) }

// "raw" holds the data bytes, or the ECU's reason when it refused.
data class TripSample(val channel: TripChannel, val value: MeasuredValue?, val outcome: TripOutcome, val raw: List<Int>?,
                      val resumed: Boolean = false)

data class SampleBatch(val sequence: Long, val connection: Int, val sentMs: Long, val receivedMs: Long,
                       val samples: List<TripSample>, val event: String? = null)

enum class TripEnd(val label: String, val complete: Boolean = false) {
    Stopped("Stopped by driver", true), EngineOff("Engine off", true), Lost("Connection lost"),
    // Nothing sets Changed and Unconfirmed any more. Trips of builds 2 and 3 can hold them.
    Changed("Different car"), Unconfirmed("Car not confirmed"), Space("Low storage"), Overflow("Writer fell behind"),
    Failed("Storage failure"), Interrupted("Interrupted"), Permission("Bluetooth access lost")
}

data class TripSummary(val name: String, val started: Long, val durationMs: Long, val reason: TripEnd,
                       val channels: Map<String, Long>, val gaps: Int)

// One background writer and one open trip. A successful append includes its durable checkpoint.
interface TripStore {
    fun recover(): TripSummary?
    fun edit(id: String, note: String?): TripSummary? // Null deletes a finished trip.
    fun freeBytes(): Long
    fun begin(header: TripHeader)
    fun identify(header: TripHeader)
    fun append(batches: List<SampleBatch>)
    fun finish(end: TripEnd, durationMs: Long, elapsedMs: Long)
    // Reads the just-finished trip. A read failure cannot change its saved outcome.
    fun summary(): TripSummary?
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement

data class TripHeader(val id: String, val carId: String?, val name: String, val started: Long)

data class TripChannel(val ecu: String, val protocol: String, val request: String, val field: Measurement,
                       val confirmed: Boolean, val fileId: String?, val version: Int?, val source: String)

data class TripSample(val channel: TripChannel, val value: MeasuredValue?, val outcome: String, val raw: List<Int>?)

data class SampleBatch(val sequence: Long, val connection: Int, val sentMs: Long, val receivedMs: Long,
                       val samples: List<TripSample>, val event: String? = null)

enum class TripEnd(val label: String, val complete: Boolean = false) {
    Stopped("Stopped by driver", true), EngineOff("Engine off", true), Lost("Connection lost"),
    Changed("Different car"), Unconfirmed("Car not confirmed"), Space("Low storage"), Overflow("Writer fell behind"),
    Failed("Storage failure"), Interrupted("Interrupted"), Permission("Bluetooth access lost")
}

data class TripSummary(val name: String, val started: Long, val durationMs: Long, val reason: TripEnd,
                       val channels: Map<String, Long>, val gaps: Int)

// One background writer. A successful append includes its durable checkpoint.
interface TripStore {
    fun recover(): TripSummary?
    fun freeBytes(): Long
    fun begin(header: TripHeader)
    fun append(id: String, batches: List<SampleBatch>)
    fun finish(id: String, end: TripEnd, durationMs: Long, elapsedMs: Long): TripSummary?
}

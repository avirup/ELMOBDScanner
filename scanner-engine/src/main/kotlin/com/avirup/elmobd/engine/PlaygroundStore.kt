package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem

// One answer as bytes. "raw" holds the data, or the ECU's reason when it refused.
data class BlockReply(val protocol: Protocol, val ecu: String, val request: RequestItem, val outcome: TripOutcome, val raw: List<Int>?)

// "label" is what the driver wrote about it. "privateIds" stay on the phone and are removed from what is shared.
// "test" and "order" are null for a recording without a test.
data class RecordingHeader(val id: String, val carId: String?, val name: String, val label: String, val started: Long,
                           val mainEcu: String?, val privateIds: List<String> = emptyList(),
                           val test: String? = null, val order: String? = null)

data class ReplyBatch(val sequence: Long, val connection: Int, val sentMs: Long, val receivedMs: Long,
                      val replies: List<BlockReply>, val event: String? = null, val steps: List<StepRecord> = emptyList())

// "answers" counts the replies with data, and "misses" all others.
data class RecordedRequest(val ecu: String, val wire: String, val answers: Int, val misses: Int)

data class BlockRecording(val header: RecordingHeader, val durationMs: Long, val end: TripEnd, val gaps: Int,
                          val requests: List<RecordedRequest>)

// One reply of a saved recording, or an event such as a gap.
class RecordedReply(val connection: Int, val sentMs: Long, val receivedMs: Long, val ecu: String, val wire: String,
                    val outcome: TripOutcome?, val raw: List<Int>, val event: String? = null)

// One background writer and one open recording. A successful append is durable. Apart from the trips on purpose, so that
// a recording can never be counted as one.
interface PlaygroundStore {
    // Ends what the phone interrupted.
    fun recover()
    fun freeBytes(): Long
    fun begin(header: RecordingHeader)
    fun append(batches: List<ReplyBatch>)
    // Drops a recording without a reply.
    fun finish(end: TripEnd, durationMs: Long)
    // The finished ones, the newest first.
    fun list(): List<BlockRecording>
    // In the order of the replies.
    fun read(id: String): List<RecordedReply>
    // The finished steps of a test.
    fun steps(id: String): List<StepRecord> = emptyList()
    fun delete(id: String)
}

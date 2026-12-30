package com.avirup.elmobd.playground

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.engine.Block
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.LiveBlock
import com.avirup.elmobd.engine.PlaygroundPhase
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.RecordedRequest
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripOutcome
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.elapsed
import com.avirup.elmobd.ui.plain
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

// Every block that can be read from this car now.
internal fun CarMap.blocks(protocol: Protocol): List<Block> =
    if (!protocol.isCan) emptyList() else ecus.filter { protocol.isEcu(it.address) }
        .flatMap { ecu -> ecu.blocks.map { Block(protocol, ecu.address, it.request, it.bytes) } }

// Short text that Android can save.
internal val Block.mark get() = "$ecu/${request.wire}"

// Why nothing can be watched or recorded. Null when it can.
internal fun watchProblem(state: PlaygroundState, trip: TripState, answering: Boolean, discovered: Boolean): String? = when {
    state.recording -> null
    state.scanning -> "Wait until the app has looked for blocks."
    trip.active -> "Stop recording the trip first."
    trip.scanning -> "Wait for the diagnostic scan."
    !answering -> "Connect to the car first."
    trip.opening -> "Opening trip history…"
    !state.opened -> if (state.message == null) "Opening recordings…" else "Recording is not possible."
    !discovered || !state.ready -> "Discovering car…"
    else -> null
}

internal fun countdown(state: PlaygroundState): String? = state.remaining?.takeIf { state.recording && state.phase != PlaygroundPhase.Saving }
    ?.let { "No answer from the car. The recording ends in ${elapsed(it.coerceAtLeast(0L) + 999L)}" }

internal fun rate(perSecond: Double, locale: Locale = Locale.getDefault()) =
    "${BigDecimal(perSecond).setScale(1, RoundingMode.HALF_UP).plain(locale)} replies a second"

internal fun words(live: LiveBlock?): String {
    if (live == null) return "Waiting for the first reply"
    return when (live.outcome) {
        TripOutcome.Value -> listOfNotNull(live.rate?.let { rate(it) }, "${live.changed.size} of ${counted(live.bytes.size, "byte")} changed").joinToString(" · ")
        TripOutcome.Refused -> "The ECU refuses this block at the moment"
        TripOutcome.Invalid -> "The last reply was damaged"
        TripOutcome.NoAnswer, TripOutcome.Unavailable -> "No answer to the last request"
    }
}

// Another saved car can be open while a car is connected.
internal const val NOT_THIS_CAR = "Connect to this car first."

internal val BlockRecording.title get() = header.label.ifBlank { "Recording" }
internal val BlockRecording.replies get() = requests.sumOf { it.answers }

// Nothing when the driver stopped it.
internal val BlockRecording.ending get() = when (end) {
    TripEnd.Stopped -> null
    TripEnd.Interrupted -> "Interrupted by the phone. Everything until then was saved."
    else -> "Ended early: ${end.label.lowercase()}."
}

internal val RecordedRequest.title get() = if (wire.startsWith("01")) "Reading ${wire.drop(2)}" else "Block $wire"

internal fun RecordedRequest.notes(durationMs: Long) = listOfNotNull("From $ecu",
    if (durationMs > 0) rate(answers * 1000.0 / durationMs) else null,
    "${counted(misses, "request")} without data".takeIf { misses > 0 })

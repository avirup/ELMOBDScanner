package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.engine.CandidateValue
import com.avirup.elmobd.engine.CandidateValues
import com.avirup.elmobd.engine.KnownReading
import com.avirup.elmobd.engine.PlaygroundSession
import com.avirup.elmobd.engine.RecordedReply
import com.avirup.elmobd.engine.RecordedRequest
import com.avirup.elmobd.engine.TripOutcome
import com.avirup.elmobd.engine.measurement
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.TripMessage
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.historyValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What one request brought in one recording. "changed" lists the bytes that were not always the same.
internal class Recorded(val last: List<Int>, val changed: Set<Int>, val end: Long, val known: List<KnownReading>, val values: List<CandidateValue>)

internal fun recorded(replies: List<RecordedReply>, request: RecordedRequest): Recorded? {
    // The events stay, because no line may join across a gap.
    val own = replies.filter { it.event != null || it.ecu == request.ecu && it.wire == request.wire }
    val rows = own.filter { it.outcome == TripOutcome.Value }
    val last = rows.lastOrNull() ?: return null
    val same = rows.filter { it.raw.size == last.raw.size }
    val data = CandidateValues.of(listOf(own))
    return Recorded(last.raw, last.raw.indices.filter { i -> same.any { it.raw[i] != last.raw[i] } }.toSet(), last.sentMs, data.known, data.values.sortedBy { it.place.bit })
}

// Needs no connection, and works for a car that is not saved too.
@Composable
internal fun RecordedScreen(session: PlaygroundSession, recording: BlockRecording, request: RecordedRequest, back: () -> Unit) {
    val result = historyValue(recording.header.id, request.ecu, request.wire) {
        val replies = session.replies(listOf(recording))?.first()
        replies?.let { withContext(Dispatchers.Default) { recorded(it, request) } } to (replies != null)
    }
    val data = result?.first
    if (data != null) RecordedPage(request, recording.title, data, back)
    else CardPage(request.title, back, recording.title) {
        if (result == null) Note("Reading…") else if (result.second) Note("The car gave no data for this.") else TripMessage("The recording could not be read.")
    }
}

@Composable
internal fun RecordedPage(request: RecordedRequest, title: String, data: Recorded, back: () -> Unit) = CardPage(request.title, back, title) {
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = Layout.inset), verticalArrangement = Arrangement.spacedBy(Layout.related)) {
        items(data.known) { reading ->
            val line = remember(reading) { recordedTrace(reading.moments, reading.values, data.end) }
            RecordedLine(listOfNotNull(reading.measurement.name, reading.measurement.unit).joinToString(), reading.measurement, line)
            Note("${short(reading.values.min())} to ${short(reading.values.max())} ${reading.measurement.unit.orEmpty()}", Modifier.padding(horizontal = Layout.fine))
        }
        item {
            GlowCard {
                Text("Last reply", style = MaterialTheme.typography.titleMedium)
                ByteRow(data.last, data.changed, emptySet(), Modifier.padding(vertical = Layout.related))
                Note("${data.changed.size} of ${counted(data.last.size, "byte")} changed")
            }
        }
        if (data.values.isNotEmpty()) item { CardTitle("Values that changed", data.values.size.toString()) }
        items(data.values) { value ->
            val line = remember(value) { recordedTrace(value.moments, value.values, data.end) }
            RecordedLine(value.place.title, value.place.measurement(value.place.title), line)
        }
    }
}

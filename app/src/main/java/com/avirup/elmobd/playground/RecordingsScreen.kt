package com.avirup.elmobd.playground

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.diagnostics.day
import com.avirup.elmobd.diagnostics.dayAndTime
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.privateIds
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.ListCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.elapsed
import com.avirup.elmobd.ui.phoneFormats
import com.avirup.elmobd.ui.roughly
import java.time.ZoneId
import kotlinx.coroutines.launch

// The recordings of every car. Opening one asks the car nothing.
@Composable
internal fun RecordingsScreen(scanner: ScannerRepository, back: () -> Unit, share: (String, String) -> Unit) {
    val session = scanner.playground
    val saved by session.recordings.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var problem by remember(opened) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val recording = saved?.find { it.header.id == opened }
    // The request whose replies are shown.
    var request by rememberSaveable(opened) { mutableStateOf<String?>(null) }
    val asked = recording?.requests?.find { "${it.ecu}/${it.wire}" == request }
    BackHandler(recording != null) { if (asked != null) request = null else opened = null }
    if (recording != null && asked != null) {
        RecordedScreen(session, recording, asked) { request = null }
        return
    }

    if (recording == null) RecordingList(saved, state.message, back, list) { opened = it }
    else RecordingPage(recording, problem, { opened = null }, { deleting = true }, { request = it }) {
        scope.launch {
            // Of all cars, because a recording can be older than the record of its car.
            val text = session.report(recording, scanner.cars.value?.values.orEmpty().flatMap { it.privateIds })
            if (text == null) problem = "The recording could not be read" else share("playground-recording.txt", text)
        }
    }
    if (deleting && recording != null) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete this recording?") },
        text = { Text("${dayAndTime(recording.header.started)} · ${recording.header.name}\nThis removes it from this phone.") },
        confirmButton = {
            TextButton({
                deleting = false
                opened = null
                session.delete(recording.header.id)
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
}

@Composable
internal fun RecordingList(saved: List<BlockRecording>?, message: String?, back: () -> Unit,
                           list: LazyListState = rememberLazyListState(), open: (String) -> Unit) =
    CardPage("Recordings", back) {
        val zone = ZoneId.systemDefault()
        val groups = remember(saved, zone, phoneFormats) { saved.orEmpty().groupBy { day(it.header.started, zone) } }
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(bottom = Layout.inset)) {
            message?.let { item { Note(it) } }
            if (saved == null) item { Note("Reading…") }
            else if (saved.isEmpty()) item {
                VisitHint(R.drawable.ic_record, "No recordings yet", "Open Watch blocks and record what changes while you do something.")
            }
            for ((date, entries) in groups) {
                item { CardTitle(date) }
                itemsIndexed(entries, key = { _, item -> item.header.id }) { index, item ->
                    ListCard(index, entries.size, { open(item.header.id) }) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        Note("${item.header.name} · ${phoneFormats.time(item.header.started, zone)} · ${roughly(item.durationMs)}")
                    }
                }
            }
        }
    }

@Composable
internal fun RecordingPage(recording: BlockRecording, problem: String?, back: () -> Unit, delete: () -> Unit, open: (String) -> Unit, share: () -> Unit) =
    CardPage(recording.title, back, "${recording.header.name} · ${dayAndTime(recording.header.started)}",
        action = { TextButton(share) { Text("Share") } }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            problem?.let { Note(it) }
            GlowCard {
                StatisticsRow(listOf("Length" to elapsed(recording.durationMs), "Replies" to recording.replies.toString(),
                    "Gaps" to recording.gaps.toString()))
                recording.ending?.let { Note(it) }
            }
            CardTitle("What was read", recording.requests.size.toString())
            PlainCard {
                recording.requests.forEachIndexed { index, request ->
                    if (index > 0) CardDivider()
                    CardLink(request.title, request.notes(recording.durationMs).joinToString(" · "), R.drawable.ic_activity) { open("${request.ecu}/${request.wire}") }
                }
            }
            Note("A shared recording leaves out the VIN, the engine serial and the registration, and also your text and the name of the car.",
                Modifier.padding(horizontal = Layout.fine, vertical = Layout.gap))
            Action("Delete recording", Modifier.fillMaxWidth(), secondary = true, icon = R.drawable.ic_trash, onClick = delete)
        }
    }

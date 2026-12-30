package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.ENGINE_SPEED
import com.avirup.elmobd.engine.LlmContents
import com.avirup.elmobd.engine.LlmPackage
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.Shelf
import com.avirup.elmobd.engine.gaugeLimits
import com.avirup.elmobd.engine.llmPackage
import com.avirup.elmobd.engine.privateIds
import com.avirup.elmobd.engine.with
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.TripMessage
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.historyValue
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFile
import java.util.UUID
import kotlinx.coroutines.launch

// Where the red zone of this car begins. Null when it is not known.
internal fun CarRecord.redLine(file: VehicleFile?) = gaugeLimits(ENGINE_SPEED, tuning, file).redFrom

private class Prepared(val made: LlmPackage?)

// Makes the text for an LLM. It is marked as sent only when the driver shares or copies it, so that a reply can belong to it.
@Composable
internal fun AskScreen(scanner: ScannerRepository, record: CarRecord?, file: VehicleFile?, shelf: Shelf?, back: () -> Unit, share: (String, String) -> Unit) =
    WithStudy(scanner, shelf, "Ask an LLM", back) { place, studied ->
        // In a run of the experiment nothing of the vehicle file may show, except the size of the engine.
        val shown = file.takeIf { place.run == null }
        val id = rememberSaveable { UUID.randomUUID().toString().take(8) }
        val scope = rememberCoroutineScope()
        val clipboard = LocalClipboardManager.current
        val prepared = historyValue(studied, id, file) {
            Prepared(place.open()?.let { found ->
                // Of all cars, because a recording can be older than the record of its car.
                val private = scanner.cars.value?.values.orEmpty().flatMap { it.privateIds }
                llmPackage(id, System.currentTimeMillis(), LlmContents(studied.replies, studied.profiles, if (shown == null) found else found.with(shown),
                    file?.vehicle, shown, record?.redLine(file), private))
            })
        }
        val made = prepared?.made
        fun send(deliver: (String) -> Unit) {
            val text = made?.text ?: return
            scope.launch {
                if (place.change { found -> (if (shown == null) found else found.with(shown)).exported(made.mark) }) deliver(text)
            }
        }
        if (made?.text == null || made.mark.blocks.isEmpty()) CardPage("Ask an LLM", back) {
            when {
                prepared == null -> Note("Writing the text…")
                made != null && made.mark.blocks.isEmpty() -> VisitHint(R.drawable.ic_search, "Nothing to explain yet",
                    "The recordings of this car hold only known readings. Look for its own blocks first, then record them.")
                made == null -> TripMessage(scanner.findings.problem.value ?: "The findings of this car could not be read.")
                else -> TripMessage("Nothing can be shared, because the text would still hold a private ID.")
            }
        }
        else AskPage(made.text.orEmpty(), made.left, back, { send { clipboard.setText(AnnotatedString(it)) } }) { send { share("playground-export.txt", it) } }
    }

@Composable
internal fun AskPage(text: String, left: Int, back: () -> Unit, copy: () -> Unit, share: () -> Unit) =
    CardPage("Ask an LLM", back, footer = {
        Column {
            Action("Copy text", Modifier.fillMaxWidth().padding(top = Layout.gap), secondary = true, onClick = copy)
            FooterAction("Share", onClick = share)
        }
    }) {
        val lines = remember(text) { text.lines() }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = Layout.inset)) {
            item {
                GlowCard {
                    Text("This is everything that leaves the phone", style = MaterialTheme.typography.titleMedium)
                    StatisticsRow(listOf("Size" to "${(text.length + 1023) / 1024} KB", "Lines" to lines.size.toString()))
                    Note("The VIN, the engine serial and the registration are left out. An ID in an unusual code cannot be recognised, so look through the text. The company behind the LLM will have the data.")
                    if (left > 0) Note("${counted(left, "less useful value")} did not fit.")
                    Note("Then bring the reply back with Read a reply.")
                }
                CardTitle("The text")
            }
            items(lines) { Note(it) }
        }
    }

package com.avirup.elmobd.playground

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.Shelf
import com.avirup.elmobd.engine.belongs
import com.avirup.elmobd.engine.checkedAgainst
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.TripMessage
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.PlaygroundActions
import com.avirup.elmobd.vehicles.Reply
import com.avirup.elmobd.vehicles.ReplyError
import com.avirup.elmobd.vehicles.ReplyReader
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.with
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// One byte more than allowed is enough to see that it is too large.
internal fun readShared(resolver: ContentResolver, uri: Uri): String? = try {
    resolver.openInputStream(uri)?.use { input ->
        val bytes = ByteArray(ReplyReader.MAX_BYTES + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            size += count
        }
        String(bytes, 0, size, Charsets.UTF_8)
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

// Takes the reply by paste, as a file or shared from another app. Nothing is saved before the driver agrees.
@Composable
internal fun ReplyScreen(app: ScannerApp, record: CarRecord?, file: VehicleFile?, back: () -> Unit, saved: (Shelf) -> Unit) {
    val car = record?.id
    val shared by app.sharedReply.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shelf by remember(car) { mutableStateOf<Shelf?>(null) }
    var reply by remember(car) { mutableStateOf<Reply?>(null) }
    var items by remember(car) { mutableStateOf(PlaygroundActions.all) }
    var problem by remember(car) { mutableStateOf<String?>(null) }

    suspend fun take(text: String?) {
        reply = null
        problem = null
        if (text == null) {
            problem = "The file could not be read"
            return
        }
        val place = car?.let { app.scanner.findings.belongs(it, text) }
        val found = place?.open()
        if (found == null) {
            problem = app.scanner.findings.problem.value ?: "The findings of this car could not be read"
            return
        }
        shelf = place
        items = PlaygroundActions.all + found.own
        try {
            reply = withContext(Dispatchers.Default) { ReplyReader(found, red = record.redLine(file)).read(text) }
        } catch (failure: ReplyError) {
            problem = failure.message
        }
    }
    LaunchedEffect(shared, car) {
        val text = shared ?: return@LaunchedEffect
        if (car == null) return@LaunchedEffect
        take(text)
        app.sharedReply.value = null
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { take(withContext(Dispatchers.IO) { readShared(context.contentResolver, uri) }) }
    }
    val now = reply
    BackHandler(now != null) { reply = null }
    if (now == null) ReplyEntry(car != null, problem, back, { scope.launch { take(clipboard.getText()?.text.orEmpty()) } }) { pick.launch(arrayOf("text/*", "application/json")) }
    else ReplyPreview(now, items, { reply = null }) {
        scope.launch {
            val place = shelf
            // What older recordings contradict is ruled out before anybody drives for it.
            val older = place?.recordings(app.scanner.playground, app.scanner.playground.recordings.value.orEmpty().of(place.car))
            if (place != null && place.change(accepted = true) { found -> found.with(now).let { if (older == null) it else it.checkedAgainst(older) } }) saved(place)
            else {
                reply = null
                problem = app.scanner.findings.problem.value ?: "The reply could not be saved"
            }
        }
    }
}

@Composable
internal fun ReplyEntry(known: Boolean, problem: String?, back: () -> Unit, paste: () -> Unit, open: () -> Unit) = CardPage("Read a reply", back) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
        problem?.let { TripMessage(it) }
        if (!known) VisitHint(R.drawable.ic_car_front, "The car is not saved", "Findings belong to a saved car. Save this one in the garage first.")
        else {
            VisitHint(R.drawable.ic_download, "Bring the reply back", "Copy the whole reply of the LLM and paste it here. You can also open it as a file, or share it to this app.")
            Action("Paste", Modifier.fillMaxWidth().padding(top = Layout.inset), onClick = paste)
            Action("Open a file", Modifier.fillMaxWidth().padding(top = Layout.gap), secondary = true, icon = R.drawable.ic_file, onClick = open)
        }
    }
}

@Composable
internal fun ReplyPreview(reply: Reply, items: List<ActionItem>, back: () -> Unit, save: () -> Unit) =
    CardPage("Read a reply", back, footer = {
        FooterAction("Save", enabled = reply.values.isNotEmpty() || reply.tests.isNotEmpty(), onClick = save)
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            GlowCard {
                Text("What the LLM suggests", style = MaterialTheme.typography.titleMedium)
                StatisticsRow(listOf("Values" to reply.values.size.toString(), "Tests" to reply.tests.size.toString(), "Refused" to reply.refused.size.toString()))
                Note("These are ideas. Only a test in your car can show whether they are right. Nothing starts by itself.")
            }
            if (reply.values.isNotEmpty()) {
                CardTitle("Meanings", reply.values.sumOf { it.meanings.size }.toString())
                PlainCard {
                    reply.values.forEachIndexed { index, value ->
                        if (index > 0) CardDivider()
                        for (meaning in value.meanings) MapRow(meaning.name, listOfNotNull(value.place.title, meaning.why.ifBlank { null }), "${meaning.probability} %")
                    }
                }
            }
            if (reply.tests.isNotEmpty()) {
                CardTitle("Tests", reply.tests.size.toString())
                PlainCard {
                    reply.tests.forEachIndexed { index, test ->
                        if (index > 0) CardDivider()
                        MapRow(test.title(items), test.steps.map { it.sentence(items) }, test.condition.label)
                    }
                }
            }
            if (reply.refused.isNotEmpty()) {
                CardTitle("Refused", reply.refused.size.toString())
                PlainCard { Column(Modifier.padding(Layout.inset)) { reply.refused.forEach { Note(it) } } }
            }
        }
    }

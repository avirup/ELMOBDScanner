package com.avirup.elmobd.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.StorageProblem
import com.avirup.elmobd.ui.LiveSmallAction
import com.avirup.elmobd.ui.MainEcuQuestion
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PhoneState
import com.avirup.elmobd.ui.Picture
import com.avirup.elmobd.ui.adapterNote
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.carName
import com.avirup.elmobd.ui.elapsed
import com.avirup.elmobd.ui.liveControl
import com.avirup.elmobd.ui.panel
import com.avirup.elmobd.ui.phoneFormats
import com.avirup.elmobd.ui.phoneLink
import com.avirup.elmobd.vehicles.VehicleFile
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

// The car, the trip, the time and the only controls of the dashboard, as low as it can be. Upright it has two lines and
// goes around the camera, sideways one. "hole" is null when nothing is in the way.
@Composable
internal fun DashboardHeader(app: ScannerApp, dashboards: Dashboards, files: List<VehicleFile>, wide: Boolean, hole: Hole?, mayEdit: Boolean,
                             back: () -> Unit, record: () -> Unit, edit: () -> Unit) {
    val scanner = app.scanner
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val trip by scanner.trip.state.collectAsStateWithLifecycle()
    val discovery by scanner.discovered.collectAsStateWithLifecycle()
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val phone = phoneLink(app)
    val accent = Color(dashboards.style.accent)
    // A short loss during a trip does not take the name away.
    val known = connection.car is CarState.Answering || trip.active && (current != null || selected != null)
    val name = if (known) carName(current?.let { cars?.get(it) }, selected?.file, files) else "No car connected"
    val status = headerStatus(trip, connection, phone.state, discovery.identity.complete)
    val ink = status.tone.ink(accent)
    val time = if (trip.active) elapsed(trip.elapsed) else null
    val buttons: @Composable () -> Unit = {
        LiveSmallAction(liveControl(app, phone, record), accent)
        OptionsButton(app.dashboards, dashboards, accent, if (wide) 40.dp else 48.dp, mayEdit, edit)
    }
    if (wide) WideHeader(name, status, ink, time, back, buttons)
    else HeaderLayout(hole, words = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Target(R.drawable.ic_arrow_left, "Back", 48.dp, MaterialTheme.colorScheme.onSurface, back)
            Column(Modifier.padding(start = 4.dp).weight(1f)) {
                Line(name, 15, MaterialTheme.colorScheme.onSurface, title = true)
                Status(status.text, ink, 13.5f)
            }
        }
    }, controls = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(end = 8.dp), horizontalAlignment = Alignment.End) {
                Clock(17)
                time?.let { Line(it, 14, ink) }
            }
            buttons()
        }
    })
    MainEcuButton(scanner)
    // Recover the tile space after a result. Home keeps the full message.
    var dismissed by remember(trip.message) { mutableStateOf(false) }
    LaunchedEffect(trip.message, trip.opened) {
        if (trip.message != null && trip.opened) {
            delay(8.seconds)
            dismissed = true
        }
    }
    // Only what the few words above cannot say: how the last trip ended, and why the last try to connect failed.
    val note = trip.message.takeIf { !dismissed && !trip.active }
        ?: panel(phone.state, connection, adapterNote(phone.name), null).note
            .takeIf { connection is ScannerState.Failed && phone.state == PhoneState.Ready }
    note?.let { Note(it, Modifier.fillMaxWidth().padding(bottom = 4.dp)) }
}

// The clock stays in the middle, whatever is beside it.
@Composable
private fun WideHeader(name: String, status: HeaderStatus, ink: Color, time: String?, back: () -> Unit, buttons: @Composable () -> Unit) =
    Row(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top)).fillMaxWidth().heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Target(R.drawable.ic_arrow_left, "Back", 40.dp, MaterialTheme.colorScheme.onSurface, back)
            Line(name, 17, MaterialTheme.colorScheme.onSurface, Modifier.padding(start = 4.dp), title = true)
        }
        Clock(20)
        Row(Modifier.weight(1f), Arrangement.End, Alignment.CenterVertically) {
            Status(status.text, ink, 16f, Modifier.padding(start = 12.dp, end = 10.dp).weight(1f, fill = false))
            time?.let { Line(it, 18, ink, Modifier.padding(end = 12.dp), title = true) }
            buttons()
        }
    }

@Composable
private fun Tone.ink(accent: Color) = when (this) {
    Tone.Recording -> MaterialTheme.colorScheme.error
    Tone.Ready -> accent
    Tone.Attention -> MaterialTheme.colorScheme.tertiary
    Tone.Idle -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun Status(text: String, ink: Color, size: Float, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.padding(end = 6.dp).size(9.dp).background(ink, CircleShape))
    Text(text, color = ink, style = MaterialTheme.typography.bodySmall.copy(fontSize = size.sp, lineHeight = (size + 3.5f).sp),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// Digits of one width, so that a running time does not shake.
@Composable
private fun Line(text: String, size: Int, ink: Color, modifier: Modifier = Modifier, title: Boolean = false) =
    Text(text, modifier, ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.run { if (title) titleMedium else bodySmall }
            .copy(fontSize = size.sp, lineHeight = (size + 4).sp, fontFeatureSettings = "tnum"))

// The phone hides its own clock here. The setting of the phone decides between 12 and 24 hours.
@Composable
private fun Clock(size: Int) {
    val formats = phoneFormats
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            // Frames stop when the app leaves the foreground.
            withFrameNanos { }
            value = System.currentTimeMillis()
            delay(1.seconds)
        }
    }
    Line(formats.clock(now, ZoneId.systemDefault()), size, MaterialTheme.colorScheme.onSurface, title = true)
}

// Narrow, to leave room for words. Compose also accepts touches around it, up to 48 dp.
@Composable
private fun Target(icon: Int, label: String, height: Dp, ink: Color, onClick: () -> Unit) =
    Box(Modifier.size(32.dp, height).clickable(role = Role.Button, onClick = onClick), Alignment.Center) { Picture(icon, label, 22, ink) }

@Composable
private fun OptionsButton(store: DashboardStore, dashboards: Dashboards, accent: Color, height: Dp, mayEdit: Boolean, edit: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(start = 4.dp)) {
        Target(R.drawable.ic_sliders_horizontal, "Dashboard options", height, accent) { menu = true }
        Options(store, dashboards, menu, mayEdit, { menu = false }, edit)
    }
}

@Composable
private fun Options(store: DashboardStore, dashboards: Dashboards, open: Boolean, mayEdit: Boolean, close: () -> Unit, edit: () -> Unit) {
    val problem by store.problem.collectAsStateWithLifecycle()
    DropdownMenu(open, close) {
        for (style in DashStyle.entries) Option(style.title, style == dashboards.style) {
            store.change { it.copy(style = style) }
            close()
        }
        HorizontalDivider()
        for (turn in Turn.entries) Option(turn.title, turn == dashboards.turn) {
            store.change { it.copy(turn = turn) }
            close()
        }
        HorizontalDivider()
        DropdownMenuItem({ Text("Edit tiles") }, {
            close()
            edit()
        }, enabled = mayEdit)
        if (!mayEdit) Note("Edit while disconnected, or while\nparked and not recording.", Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        problem?.let { Note(words(it), Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
    }
}

private fun words(problem: StorageProblem) = when (problem) {
    StorageProblem.Damaged -> "The saved layouts could not be read,\nso the original ones are shown."
    StorageProblem.NotSaved -> "The layouts cannot be saved."
}

@Composable
private fun Option(title: String, chosen: Boolean, choose: () -> Unit) = DropdownMenuItem({ Text(if (chosen) "✓ $title" else title) }, choose)

// Without an answer, the tiles do not know which ECU they belong to. Rare, so it has a line of its own.
@Composable
private fun MainEcuButton(scanner: ScannerRepository) {
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    if ((main as? MainEcu.Open)?.candidates.orEmpty().size < 2) return
    TextButton({ asking = true }) { Text("Choose ECU") }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, text = { MainEcuQuestion(scanner) },
        confirmButton = { TextButton({ asking = false }) { Text("Later") } })
}

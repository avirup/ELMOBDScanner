package com.avirup.elmobd.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.StorageProblem
import com.avirup.elmobd.ui.LiveTextAction
import com.avirup.elmobd.ui.MainEcuQuestion
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PhoneState
import com.avirup.elmobd.ui.Picture
import com.avirup.elmobd.ui.adapterNote
import com.avirup.elmobd.ui.countdown
import com.avirup.elmobd.ui.liveControl
import com.avirup.elmobd.ui.phoneLink
import com.avirup.elmobd.ui.recordingHint
import com.avirup.elmobd.ui.recordingStatus
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.carName
import com.avirup.elmobd.ui.panel
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.delay

// The car, the state of the connection and the only controls of the dashboard.
@Composable
internal fun DashboardHeader(app: ScannerApp, dashboards: Dashboards, files: List<VehicleFile>, mayEdit: Boolean,
                             back: () -> Unit, record: () -> Unit, edit: () -> Unit) {
    val scanner = app.scanner
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val trip by scanner.trip.state.collectAsStateWithLifecycle()
    val discovery by scanner.discovered.collectAsStateWithLifecycle()
    val answering = connection.car is CarState.Answering
    val countdownText = countdown(trip)
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val phone = phoneLink(app)
    val panel = panel(phone.state, connection, adapterNote(phone.name), null)
    val accent = Color(dashboards.style.accent)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Picture(R.drawable.ic_arrow_left, "Back") }
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Dashboard options", role = Role.Button) { menu = true }) {
                val name = if (answering) carName(current?.let { cars?.get(it) }, selected?.file, files) else "No car connected"
                Text(countdownText ?: name, style = MaterialTheme.typography.titleMedium,
                    maxLines = if (countdownText == null) 1 else 2, overflow = TextOverflow.Ellipsis)
                val status = if (trip.active) recordingStatus(trip)
                    else "${panel.title} · ${dashboards.style.title}"
                Text(status, color = accent, style = MaterialTheme.typography.bodySmall,
                    maxLines = if (trip.active) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
            Options(app.dashboards, dashboards, menu, mayEdit, { menu = false }, edit)
        }
        EcuButton(scanner)
        LiveTextAction(liveControl(app, phone, record))
        IconButton({ menu = true }) { Picture(R.drawable.ic_sliders_horizontal, "Dashboard options", tint = accent) }
    }
    // Recover the tile space after a result. Home keeps the full message.
    var dismissed by remember(trip.message) { mutableStateOf(false) }
    LaunchedEffect(trip.message, trip.opened) {
        if (trip.message != null && trip.opened) {
            delay(8_000)
            dismissed = true
        }
    }
    val status = if (dismissed) trip.copy(message = null) else trip
    // Why the last try failed, because Connect is on this page too.
    val failure = panel.note.takeIf { connection is ScannerState.Failed && phone.state == PhoneState.Ready }
    (recordingHint(status, answering, discovery.identity.complete) ?: failure)?.let {
        Note(it, Modifier.fillMaxWidth().padding(bottom = 4.dp))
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

// Without an answer, the tiles do not know which ECU they belong to.
@Composable
private fun EcuButton(scanner: ScannerRepository) {
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    if ((main as? MainEcu.Open)?.candidates.orEmpty().size < 2) return
    TextButton({ asking = true }) { Text("Choose ECU") }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, text = { MainEcuQuestion(scanner) },
        confirmButton = { TextButton({ asking = false }) { Text("Later") } })
}

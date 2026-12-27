package com.avirup.elmobd.check

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.BuildConfig
import com.avirup.elmobd.engine.Verdict
import com.avirup.elmobd.scanner.BluetoothEnvironment
import com.avirup.elmobd.scanner.BluetoothState

// A plain screen for step 1 only. The finished connection screens come in step 7.
@Composable
fun CheckScreen(bluetooth: BluetoothEnvironment, runner: CheckRunner, refused: Boolean, allow: () -> Unit,
                openAppSettings: () -> Unit, openBluetooth: () -> Unit, share: (String) -> Unit) {
    val state by bluetooth.state.collectAsStateWithLifecycle()
    val report by runner.report.collectAsStateWithLifecycle()
    val saved by runner.saved.collectAsStateWithLifecycle()
    val running = report?.running == true
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }

    val window = (LocalContext.current as Activity).window
    DisposableEffect(running) {
        if (running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFFB84D), background = Color(0xFF0C1315), surface = Color(0xFF0C1315))) {
        Surface(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.safeDrawingPadding(), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text("Adapter check", style = MaterialTheme.typography.headlineSmall)
                    Text("${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE} · ${BuildConfig.COMMIT}",
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text("Park the car, plug in the adapter and switch on the ignition. The engine can stay off. " +
                        "Close other scanner apps. The check takes one or two minutes and only reads.")
                }
                when (val now = state) {
                    BluetoothState.Unknown -> Unit
                    BluetoothState.Missing -> item { Text("This phone has no Bluetooth.") }
                    BluetoothState.NeedsPermission -> {
                        item { Need("The app needs access to nearby devices.", "Allow", allow) }
                        if (refused) item { Need("If Android no longer asks, allow Nearby devices in the app's settings.",
                            "Open app settings", openAppSettings) }
                    }
                    BluetoothState.Off -> item { Need("Bluetooth is off.", "Open Bluetooth settings", openBluetooth) }
                    is BluetoothState.Ready -> {
                        if (now.paired.isEmpty()) item { Need("Pair the adapter first.", "Open Bluetooth settings", openBluetooth) }
                        items(now.paired, key = { it.address }) { adapter ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(chosen == adapter.address,
                                enabled = !running, role = Role.RadioButton) { chosen = adapter.address },
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(chosen == adapter.address, onClick = null, enabled = !running)
                                Text("${adapter.name ?: "Unnamed"} · ${adapter.address.takeLast(5)}", Modifier.padding(start = 12.dp))
                            }
                        }
                        if (!running) item {
                            val adapter = now.paired.find { it.address == chosen }
                            Button({ adapter?.let(runner::start) }, enabled = adapter != null) { Text("Run check") }
                        }
                    }
                }
                // Outside the states above, so it stays when Bluetooth goes off.
                if (running) item { OutlinedButton(runner::stop) { Text("Stop") } }
                report?.let { r ->
                    item {
                        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(r.status, style = MaterialTheme.typography.titleMedium)
                    }
                    items(r.findings) { f ->
                        Column {
                            Text(f.question)
                            Text("${f.verdict.label} · ${f.detail}", style = MaterialTheme.typography.bodySmall, color = when (f.verdict) {
                                Verdict.Yes -> Color(0xFF8FD6A8)
                                Verdict.No -> Color(0xFFFFA08F)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            })
                        }
                    }
                }
                if (!running) saved?.let { text ->
                    item {
                        HorizontalDivider()
                        Text("Last report", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                        Text("It has no VIN and no Bluetooth address.", style = MaterialTheme.typography.bodySmall)
                        Button({ share(text) }, Modifier.padding(vertical = 8.dp)) { Text("Share report") }
                        Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Need(message: String, action: String, onClick: () -> Unit) = Column {
    Text(message)
    Button(onClick, Modifier.padding(top = 8.dp)) { Text(action) }
}

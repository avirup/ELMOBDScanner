package com.avirup.elmobdscanner

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val colors = darkColorScheme(
    background = Color(0xFF101619),
    surface = Color(0xFF1C262A),
    primary = Color(0xFF68EDC1),
    onSurfaceVariant = Color(0xFFB5C5CA)
)

class MainActivity : ComponentActivity() {
    private val link by lazy { AdapterLink(applicationContext) }
    private val access = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        link.refresh()
    }

    override fun onResume() {
        super.onResume()
        link.refresh()
    }

    override fun onStop() {
        link.disconnect()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            MaterialTheme(colorScheme = colors) {
                ScannerScreen(version, link, requestAccess = {
                    if (Build.VERSION.SDK_INT >= 31) access.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }, settings = {
                    val intent = if (link.needsAccess) {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    } else Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    startActivity(intent)
                })
            }
        }
    }
}

@Composable
private fun ScannerScreen(version: String, link: AdapterLink, requestAccess: () -> Unit, settings: () -> Unit) {
    val type = MaterialTheme.typography
    var expanded by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showSaved by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_scanner), null, Modifier.size(42.dp))
                Spacer(Modifier.width(8.dp))
                Text("ELMOBDScanner", style = type.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            Text("VEHICLE PROFILE", color = colors.primary, style = type.labelLarge)
            Text("Hyundai Eon", style = type.displaySmall, fontWeight = FontWeight.Bold)
            Text("2012 D-Lite+  ·  814 cc petrol  ·  5-speed manual", color = colors.onSurfaceVariant)
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("DETACHI Mini ELM327", style = type.titleMedium)
                    HorizontalDivider()
                    Text(link.status, color = colors.primary, style = type.titleMedium)
                    if (link.active) {
                        Text(link.selected?.label.orEmpty())
                        if (link.reply.isNotBlank()) {
                            Text("While parked, switch the ignition on. The engine may stay off.")
                            Button(onClick = link::scan, enabled = !link.scanning,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(if (link.scanning) "Discovering…" else "Discover ECU and PIDs")
                            }
                        }
                        OutlinedButton(onClick = { link.disconnect() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Disconnect")
                        }
                    } else {
                        if (link.needsAccess) {
                            Button(onClick = requestAccess) { Text("Allow nearby devices") }
                        } else if (link.devices.isNotEmpty()) {
                            Box {
                                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(link.selected?.label ?: "Select paired device")
                                }
                                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                    link.devices.forEach { adapter ->
                                        DropdownMenuItem(text = { Text(adapter.label) }, onClick = {
                                            expanded = false
                                            link.select(adapter)
                                        })
                                    }
                                }
                            }
                            Button(onClick = link::connect, enabled = link.selected != null,
                                modifier = Modifier.fillMaxWidth()) {
                                Text("Connect and identify")
                            }
                        }
                        TextButton(onClick = settings) {
                            Text(if (link.needsAccess) "App settings" else "Bluetooth settings")
                        }
                        if (!link.needsAccess) TextButton(onClick = link::refresh) { Text("Refresh devices") }
                    }
                    if (link.reply.isNotBlank()) {
                        Text("LAST ATI REPLY", style = type.labelLarge)
                        SelectionContainer { Text(link.reply, fontFamily = FontFamily.Monospace) }
                    }
                }
            }
            if (link.report.isNotBlank()) {
                Text("Discovery results", style = type.titleLarge)
                Text("Advertised support only. Live readings still need verification.")
                SelectionContainer { Text(link.report) }
            }
            if (link.transcript.isNotEmpty()) {
                OutlinedButton(onClick = { showLog = !showLog }) {
                    Text(if (showLog) "Hide raw replies" else "Show raw replies")
                }
                if (showLog) SelectionContainer { Text(link.transcript, fontFamily = FontFamily.Monospace) }
            }
            if (link.saved.isNotEmpty()) {
                TextButton(onClick = { showSaved = !showSaved }) {
                    Text(if (showSaved) "Hide saved scan" else "View last saved scan")
                }
                if (showSaved) SelectionContainer { Text(link.saved) }
            }
            Text("Read-only discovery. Leaving this screen disconnects Bluetooth.",
                color = colors.onSurfaceVariant)
            Text("${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
                color = colors.onSurfaceVariant)
            Text("Phase 1C  ·  v$version", style = type.labelLarge, color = colors.primary)
        }
    }
}

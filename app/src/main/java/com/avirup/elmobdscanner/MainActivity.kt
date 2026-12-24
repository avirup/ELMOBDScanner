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
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.selection.SelectionContainer

class MainActivity : ComponentActivity() {
    private val link get() = (application as ScannerApp).link
    private val radio = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            link.refresh()
        }
    }

    override fun onStart() {
        super.onStart()
        link.visible = true
        val filter = android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
        registerReceiver(radio, filter)
    }

    private val access = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        link.refresh()
    }

    override fun onResume() {
        super.onResume()
        link.refresh()
    }

    override fun onStop() {
        unregisterReceiver(radio)
        link.visible = false
        if (!link.liveSession) link.disconnect()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ScannerTheme {
                Launcher(version, link, requestAccess = {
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
internal fun TripAnalysis(link: AdapterLink, garage: Garage, name: String) {
    val factor = garage.factor
    val engine = garage.engine
    var open by remember { mutableStateOf(false) }
    var corrected by remember { mutableStateOf(false) }
    var ve by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var carbon by remember { mutableStateOf("") }
    var options by remember { mutableStateOf(false) }
    var mass by remember { mutableStateOf("") }
    var rolling by remember { mutableStateOf("") }
    var efficiency by remember { mutableStateOf("") }
    var gears by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("") }
    TextButton(onClick = { open = !open }) { Text(if (open) "Hide trip diagnostics" else "Experimental trip diagnostics") }
    if (!open) return
    TextButton(onClick = { options = !options }) {
        Text(if (options) "Hide model inputs" else "Optional fuel, gear and power models")
    }
    if (options) {
        Text("Leave inputs blank for recorded metrics only. " + if (engine == null) "Fuel and power models need the engine details under Vehicle."
            else "The fuel model uses ${engine.summary} and constant VE. It ignores enrichment and fuel cut.",
            style = MaterialTheme.typography.bodySmall)
        if (engine != null) OutlinedTextField(ve, { ve = it }, label = { Text("Volumetric efficiency %") }, enabled = !busy)
        if (factor != null) ToggleRow("Apply tank correction (%.3f ×)".format(factor), corrected, !busy) { corrected = it }
        if (engine != null) OutlinedTextField(price, { price = it }, label = { Text("Fuel price ₹/L") }, enabled = !busy)
        if (engine != null) OutlinedTextField(carbon, { carbon = it }, label = { Text("Tailpipe kg CO₂/L") }, enabled = !busy)
        OutlinedTextField(mass, { mass = it }, label = { Text("Loaded mass kg") }, enabled = !busy)
        OutlinedTextField(rolling, { rolling = it }, label = { Text("Rolling coefficient") }, enabled = !busy)
        if (engine != null) OutlinedTextField(efficiency, { efficiency = it }, label = { Text("Brake thermal efficiency %") },
            supportingText = { Text("Optional power and torque model. Requires VE.") }, enabled = !busy)
        val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("dashboard", 0)
        val saved = gearKey(link, garage)?.let { prefs.getString(it, "") }.orEmpty()
        if (parseRatios(saved)?.size == 5) TextButton(enabled = !busy, onClick = { gears = saved }) {
            Text("Use dashboard ratios for ${garage.name}")
        }
        OutlinedTextField(gears, { gears = it }, label = { Text("RPM per km/h · gears 1–5") },
            supportingText = { Text("Five comma-separated values, highest first") }, enabled = !busy)
    }
    OutlinedButton(enabled = !busy, onClick = {
        val ratios = if (gears.isBlank()) emptyList() else gears.split(',').map { it.trim().toDoubleOrNull() ?: Double.NaN }
        fun positive(s: String) = s.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        val input = TripSettings(positive(ve), positive(price), positive(carbon), ratios, positive(mass), positive(rolling), positive(efficiency), factor?.takeIf { corrected }, engine)
        output = when {
            ve.isNotBlank() && (input.ve == null || input.ve > 100) -> "Enter VE between 0 and 100%."
            (price.isNotBlank() || carbon.isNotBlank()) && input.ve == null -> "Enter VE to estimate fuel use."
            price.isNotBlank() && input.price == null -> "Enter a positive price."
            carbon.isNotBlank() && input.co2 == null -> "Enter a positive CO₂ factor."
            (mass.isNotBlank() || rolling.isNotBlank()) && (input.mass == null || input.rolling == null ||
                input.rolling >= 1) -> "Enter mass and a rolling coefficient between 0 and 1."
            efficiency.isNotBlank() && (input.ve == null || input.efficiency == null || input.efficiency >= 100) ->
                "Enter VE and efficiency between 0 and 100%."
            ratios.isNotEmpty() && (ratios.size != 5 || ratios.any { !it.isFinite() || it <= 0 } ||
                ratios.zipWithNext().any { it.first <= it.second }) -> "Check gear calibration."
            else -> {
                busy = true
                link.analyse(name, input) { output = it; busy = false }
                "Reading saved trips…"
            }
        }
    }) { Text("Calculate report") }
    if (output.isNotEmpty()) SelectionContainer { Text(output) }
}

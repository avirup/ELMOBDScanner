package com.avirup.elmobdscanner

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            MaterialTheme(colorScheme = colors) {
                ScannerScreen(version)
            }
        }
    }
}

@Composable
private fun ScannerScreen(version: String) {
    val type = MaterialTheme.typography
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
                    Text("Offline", color = colors.primary, style = type.headlineSmall)
                    Text("Bluetooth scanning is not available in this build. No vehicle data is being collected.",
                        color = colors.onSurfaceVariant)
                }
            }
            Text("Installation details", style = type.titleMedium)
            Text("${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
                color = colors.onSurfaceVariant)
            Text("Phase 1A  ·  v$version", style = type.labelLarge, color = colors.primary)
        }
    }
}

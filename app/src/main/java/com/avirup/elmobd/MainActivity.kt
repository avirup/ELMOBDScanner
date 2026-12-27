package com.avirup.elmobd

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.avirup.elmobd.check.CheckScreen
import java.io.File
import java.io.IOException

class MainActivity : ComponentActivity() {
    private val app get() = application as ScannerApp
    // Android does not say whether it will ask again, so a refusal only adds a way to its settings.
    private var refused by mutableStateOf(false)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        app.bluetooth.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so the system icons must be light in the phone's light mode too.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            CheckScreen(app.bluetooth, app.check, refused,
                allow = { if (Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                openAppSettings = {
                    launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                },
                openBluetooth = { launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                share = { text -> share(text) })
        }
    }

    override fun onStart() {
        super.onStart()
        // The permission or the paired adapters may have changed in Settings.
        app.bluetooth.refresh()
    }

    override fun onStop() {
        // Rotation or a theme change recreates the screen and must not end the connection.
        if (!isChangingConfigurations && !app.tripRunning) app.check.leave()
        super.onStop()
    }

    // Shared as a file, because Android limits the size of shared text.
    private fun share(text: String) {
        val file = File(cacheDir, "shared/adapter-check.txt")
        try {
            file.parentFile?.mkdirs()
            file.writeText(text)
        } catch (_: IOException) {
            return say("The report could not be prepared")
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Adapter check").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Lets the share menu read the file as well, for its preview.
        send.clipData = ClipData.newRawUri("Adapter check", uri)
        launch(Intent.createChooser(send, null))
    }

    private fun launch(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            say("This phone has no page for that")
        }
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}

package com.avirup.elmobd

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.app.NotificationManager
import android.content.pm.PackageManager
import com.avirup.elmobd.recording.RecordingService
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.avirup.elmobd.check.prepareReport
import com.avirup.elmobd.ui.PhonePages
import com.avirup.elmobd.ui.ScannerScreens
import com.avirup.elmobd.ui.readPhoneFormats
import kotlinx.coroutines.launch
import java.io.IOException

class MainActivity : ComponentActivity() {
    private val app get() = application as ScannerApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so the system icons must be light in the phone's light mode too.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            var refused by rememberSaveable { mutableStateOf(false) }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                refused = !granted
                app.bluetooth.refresh()
            }
            val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                record()
            }
            ScannerScreens(app, refused, PhonePages(
                record = {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else record()
                },
                allow = { if (Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                appSettings = {
                    openPage(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                },
                bluetooth = { openPage(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                share = { name, text -> share(name, text) }))
        }
    }

    private fun record() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val trip = app.scanner.trip
        if (!trip.reserve()) {
            say("Wait for the car to finish connecting")
            return
        }
        if (getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == false)
            say("Notifications are off. Stop recording on Home or Live data.")
        try {
            startForegroundService(Intent(this, RecordingService::class.java))
        } catch (_: RuntimeException) {
            trip.stop()
            say("Android could not start recording")
        }
    }

    override fun onStart() {
        super.onStart()
        // The language or the 12 or 24-hour switch may have changed.
        readPhoneFormats(this)
        // The permission or the paired adapters may have changed in Settings.
        app.bluetooth.refresh()
        app.connection.back()
    }

    override fun onStop() {
        // Rotation or a theme change recreates the screen and must not end the connection.
        if (!isChangingConfigurations) {
            app.check.leave()
            app.connection.leave()
        }
        super.onStop()
    }

    // Shared as a file, because Android limits the size of shared text.
    private fun share(name: String, text: String) {
        lifecycleScope.launch {
            val file = try {
                prepareReport(text) { cacheDir }
            } catch (_: IOException) {
                say("The file could not be prepared")
                return@launch
            }
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file, name)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, name.removeSuffix(".txt")).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // Lets the share menu read the file as well, for its preview.
            send.clipData = ClipData.newRawUri(name, uri)
            openPage(Intent.createChooser(send, null))
        }
    }

    private fun openPage(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            say("This phone has no page for that")
        }
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}

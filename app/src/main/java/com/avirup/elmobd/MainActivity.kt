package com.avirup.elmobd

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.avirup.elmobd.check.CheckScreen

class MainActivity : ComponentActivity() {
    private val app get() = application as ScannerApp
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = app.bluetooth.refresh()
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        app.bluetooth.refresh()
        // Android stops showing its question after two refusals.
        if (!granted && Build.VERSION.SDK_INT >= 31 &&
            !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CheckScreen(app.bluetooth, app.check,
                allow = { if (Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                openBluetooth = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                share = { text ->
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Adapter check").putExtra(Intent.EXTRA_TEXT, text), null))
                })
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        app.bluetooth.refresh()
    }

    override fun onStop() {
        unregisterReceiver(radio)
        // Rotation or a theme change recreates the screen and must not end the connection.
        if (!isChangingConfigurations) app.check.stop()
        super.onStop()
    }
}

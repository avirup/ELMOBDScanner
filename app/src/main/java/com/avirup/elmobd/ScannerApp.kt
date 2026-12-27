package com.avirup.elmobd

import android.app.Application
import com.avirup.elmobd.check.CheckRunner
import com.avirup.elmobd.scanner.BluetoothEnvironment

// Owns everything that must outlive a screen being recreated.
// Lazy because Android is not ready while this class is being built.
class ScannerApp : Application() {
    val bluetooth by lazy { BluetoothEnvironment(this) }
    val check by lazy { CheckRunner(this) }

    // Keeps the connection when the user leaves the app. Recording will set it, so it is false until then.
    var tripRunning = false
}

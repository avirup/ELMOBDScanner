package com.avirup.elmobd

import android.app.Application
import com.avirup.elmobd.check.CheckRunner
import com.avirup.elmobd.scanner.BluetoothEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

// Owns everything that must outlive a screen being recreated.
// Lazy because Android is not ready while this class is being built.
class ScannerApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val bluetooth by lazy { BluetoothEnvironment(this, scope) }
    val check by lazy { CheckRunner(this, scope) }
}

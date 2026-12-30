package com.avirup.elmobd

import android.app.Application
import com.avirup.elmobd.dashboard.DashboardStore
import com.avirup.elmobd.diagnostics.ScanFiles
import com.avirup.elmobd.playground.PlaygroundDatabase
import com.avirup.elmobd.recording.TripDatabase
import com.avirup.elmobd.recording.TripHistory
import com.avirup.elmobd.recording.TripFiles
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.scanner.BluetoothEnvironment
import com.avirup.elmobd.scanner.ConnectionLog
import com.avirup.elmobd.scanner.PhoneClock
import com.avirup.elmobd.scanner.PhoneConnection
import com.avirup.elmobd.ui.NoticeTimer
import com.avirup.elmobd.ui.design.ThemeStore
import com.avirup.elmobd.ui.readPhoneFormats
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.FindingsStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

// Owns everything that must outlive a screen being recreated.
// Lazy because Android is not ready while this class is being built.
class ScannerApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val bluetooth by lazy { BluetoothEnvironment(this, scope) }
    val log = ConnectionLog()
    internal val noticeTimer = NoticeTimer()
    val scanner by lazy { ScannerRepository(scope, PhoneClock, log = log::add, store = CarStore(File(filesDir, "cars")),
        tripStore = TripDatabase(File(filesDir, "trips.db"), BuildConfig.VERSION_CODE),
        scanStore = ScanFiles(File(filesDir, "scans")),
        playgroundStore = PlaygroundDatabase(File(filesDir, "playground.db"), BuildConfig.VERSION_CODE),
        findingsStore = FindingsStore(File(filesDir, "cars"))) }
    internal val history by lazy { TripHistory(File(filesDir, "trips.db")) }
    internal val tripFiles by lazy { TripFiles(this, history, scope) }
    // The test that starts when Android has answered. Null for a plain recording.
    internal var plan: PlannedRun? = null
    // The text that another app shared, until the Playground has read it.
    internal val sharedReply = MutableStateFlow<String?>(null)
    val dashboards by lazy { DashboardStore(scope, File(filesDir, "dashboards.json")) }
    internal val themes by lazy {
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        ThemeStore(scope, prefs.all["preset"] as? String) { key ->
            prefs.edit().putString("preset", key).commit()
        }
    }
    val connection by lazy { PhoneConnection(getSharedPreferences("connection", MODE_PRIVATE), scanner, log) }

    override fun onCreate() {
        super.onCreate()
        readPhoneFormats(this)
    }
}

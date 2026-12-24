package com.avirup.elmobdscanner

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.concurrent.thread

// Main-thread admission and lifecycle. CaptureExecution owns the worker and
// RecordingSession owns the token, service and files for one accepted operation.
internal class CaptureController(
    private val context: Context,
    private val history: SharedPreferences,
    private val recordings: RecordingRepository,
    private val dispatcher: OperationDispatcher,
    private val diagnostics: DiagnosticsController,
    private val discovery: DiscoveryController,
    private val preview: LivePreview,
    private val bluetooth: ConnectionController,
    private val vehicles: VehicleTests
) {
    private val main = Handler(Looper.getMainLooper())
    private val session get() = dispatcher.active
    val recording get() = session != null
    val stopping get() = session?.stopping == true
    val pendingStart get() = dispatcher.pending != null
    internal val control: RecordingControl? get() = session?.takeIf { it.options.operation.background }
    var validCounts by mutableStateOf(emptyMap<String, Int>())
        private set
    var startedAt by mutableLongStateOf(0L)
        private set
    internal var visible = false
    internal val liveSession get() = control != null
    internal val reconnecting get() = session?.state == SessionState.RECOVERING
    internal var autoStart by mutableStateOf(history.getBoolean("autoStart", true))
    val autoStartEnabled get() = visible && vehicleEnabled && autoStart
    internal var compressLogs by mutableStateOf(history.getBoolean("compressLogs", true))
    internal var graceMinutes by mutableStateOf(history.getInt("graceMinutes", 2))
    internal var autoEnd by mutableStateOf(history.getBoolean("autoEnd", true))
    internal var quality by mutableStateOf("")
        private set
    internal var lastSession by mutableStateOf(history.getString("sessionResult", "").orEmpty())
        private set

    init {
        recordings.recoverInterrupted { lastSession = it }
    }

    private var lastScreen by mutableStateOf("Live data")
    private var lastTitle by mutableStateOf("")
    val taskScreen get() = dispatcher.pending?.screen ?: lastScreen
    val taskTitle get() = dispatcher.pending?.title ?: lastTitle
    var requestCount by mutableStateOf(0)
        private set
    val markedTest get() = session?.options?.marked == true
    internal var markers by mutableStateOf(emptyList<Marker>())
        private set
    internal var userMarkerCount by mutableStateOf(0)
        private set

    internal fun mark(label: String) {
        if (!recording || (!markedTest && !liveSession) || stopping) return
        val marker = session?.events?.mark(if (liveSession) "User marker ${userMarkerCount + 1}" else label) ?: return
        userMarkerCount++
        markers = listOf(marker) + markers.take(9)
    }

    var sessionBytes by mutableLongStateOf(0L)
        private set

    var vehicleEnabled by mutableStateOf(history.getBoolean("vehicleEnabled",true))
    var reconnectEnabled by mutableStateOf(history.getBoolean("reconnectEnabled",true))
    internal val phoneOnlySession get() = session?.phoneOnly == true
    val hasPhoneInput get() = gpsEnabled || accelerometer || gyroscope
    var gpsEnabled by mutableStateOf(history.getBoolean("gps", true) &&
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    var accelerometer by mutableStateOf(history.getBoolean("accel", false))
    var motionHz by mutableStateOf(history.getInt("motionHz", 100))
    var gyroscope by mutableStateOf(history.getBoolean("gyro", false))
    var saveRaw by mutableStateOf(history.getBoolean("saveRaw", true))

    fun saveOptions() {
        history.edit().putInt("graceMinutes", graceMinutes).putBoolean("compressLogs", compressLogs)
            .putBoolean("autoStart", autoStart).putBoolean("autoEnd", autoEnd)
            .putInt("motionHz", motionHz).putBoolean("accel", accelerometer).putBoolean("gyro", gyroscope)
            .putBoolean("vehicleEnabled",vehicleEnabled).putBoolean("reconnectEnabled",reconnectEnabled)
            .putBoolean("saveRaw", saveRaw).putBoolean("gps", gpsEnabled).apply()
    }
    var phoneStatus by mutableStateOf("")
        private set
    fun startRecording() {
        dispatcher.request(if (vehicleEnabled) CaptureOperation.Trip else CaptureOperation.Phone)
    }

    private val locationGranted get() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun admissionState() = AdmissionState(
        scanning = discovery.scanning,
        managingFiles = recordings.managingFiles,
        visible = visible,
        phoneInput = accelerometer || gyroscope || (gpsEnabled && locationGranted),
        needsAccess = bluetooth.needsAccess,
        connected = bluetooth.active && preview.ecuResponding,
        targets = discovery.targets,
        guidedReady = diagnostics.cycle?.drive == "",
        paired = discovery.tuning != null,
        eon = discovery.eon,
        vehicle = vehicles.vehicle,
        previewBusy = preview.pollBusy,
        storageAvailable = context.filesDir.usableSpace >= RecordingWriter.MIN_FREE_BYTES,
        locationGranted = locationGranted
    )

    internal fun reportDenial(reason: Refusal) {
        if (!recording && !pendingStart && !discovery.scanning) bluetooth.showStatus(reason.message)
        if (reason == Refusal.STORAGE || reason == Refusal.SERVICE) lastSession = reason.message
        if (visible) android.widget.Toast.makeText(context, reason.message, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun startOperation(request: OperationRequest): Admission = when (request) {
        OperationRequest.Rediscover -> discovery.scan(bluetooth, preview).also {
            if (it == Admission.Started) {
                lastScreen = request.screen
                lastTitle = request.title
            }
        }
        is CaptureOperation -> beginCapture(request)
    }

    private fun beginCapture(op: CaptureOperation): Admission {
        val phoneOnly = op == CaptureOperation.Phone
        if (phoneOnly && bluetooth.connection != null) bluetooth.disconnect()
        val background = op.background
        val useEon = !phoneOnly && discovery.eon
        val available = discovery.targets.sortedBy { if (it == 12 || it == 13) 0 else 1 }
            .map { "01" + hex(it) } + "ATRV"
        val scanner = bluetooth.selected?.label.orEmpty() + " · " + discovery.protocol
        val config = if (op.diagnostic) {
            diagnostics.options(op, available, discovery.advertisedPids.toSet(), scanner, discovery.tuning, useEon)
                .copy(protocolNumber=discovery.match?.protocol)
        } else {
            CaptureOptions(op, gpsEnabled && locationGranted, accelerometer, gyroscope, motionHz,
                compressLogs && (accelerometer || gyroscope), saveRaw, reconnectEnabled, autoEnd, graceMinutes,
                available, discovery.advertisedPids.toSet(), scanner, discovery.tuning.takeUnless { phoneOnly },
                discovery.polling, null,
                ResearchPlan(activeBlocks, emptyList()), useEon, false)
        }
        val fuel = if (op is CaptureOperation.Marked || background && useEon && config.vehicleTest == null) FuelEngine(context.fuelConfig()) else null
        val current = RecordingSession(context, config, recordings, ::cancelCapture, bluetooth::radioOff) {
            diagnostics.progress?.headline(SystemClock.elapsedRealtime()) ?: bluetooth.status
        }
        val lease = if (phoneOnly) null else bluetooth.connection?.acquire(
            if (op.diagnostic) ScannerOwner.DIAGNOSTICS else ScannerOwner.RECORDING
        ) ?: return Admission.Denied(Refusal.LEASE)
        dispatcher.begin(current)
        try {
            current.startService()
        } catch (_: RuntimeException) {
            dispatcher.complete(current)
            lease?.release()
            preview.resetPreview()
            return Admission.Denied(Refusal.SERVICE)
        }
        preview.captureStarted()
        lastScreen = op.screen
        lastTitle = op.title
        startedAt = current.clock.startMs
        userMarkerCount = 0
        markers = emptyList()
        requestCount = 0
        sessionBytes = 0
        phoneStatus = ""
        quality = ""
        preview.clearLive()
        validCounts = emptyMap()
        if (op.diagnostic) {
            diagnostics.started(config.full)
            preview.window.clear()
        } else {
            preview.window.startTrip()
            config.cachedReadings.filter { it.command !in preview.window.signals }.forEach(preview.window::accept)
        }
        bluetooth.showStatus("Starting ${op.title}…")
        recordings.clearExportStatus()
        fun update(action: () -> Unit) {
            main.post { if (session === current) action() }
        }
        val feedback = CaptureFeedback(
            status = { message -> update { if (!stopping) bluetooth.showStatus(message) } },
            count = { update { requestCount++ } },
            size = { bytes, summary -> update { sessionBytes = bytes; quality = summary } },
            sample = { tx, derived -> update {
                if (op.diagnostic) diagnostics.window.accept(tx) else {
                    preview.window.accept(tx)
                    derived.forEach(preview.window::accept)
                    preview.recorded(tx)
                    if (tx.received) {
                        val count = validCounts.getOrDefault(tx.command, 0) + 1
                        validCounts = validCounts + (tx.command to count)
                    }
                }
            } },
            sensors = { message -> update { phoneStatus = message } },
            progress = { progress -> update { diagnostics.updateProgress(progress) } },
            gap = { update { bluetooth.dropTransport(); preview.window.clear(); preview.clearLive() } },
            storageError = { update { discovery.storageFailed() } }
        )
        val initial = lease?.let { Acquisition(it, config.commands, config.initialSession, config.initialMemory) }
        val execution = CaptureExecution(current, feedback, fuel, Observations(config.initialSession?.pair?.ecu,
            if (config.operation == CaptureOperation.Trip) discovery.evidence else emptyMap()),
            discovery.store, bluetooth::recover) { preview.dashboardMetrics }
        thread(name = "ELM-capture") {
            try {
                execution.execute(initial)
                execution.runner?.takeIf { current.name in execution.files }?.let { runner ->
                    runCatching { vehicles.save(runner.plan, current.name, System.currentTimeMillis(), runner.results(), runner.passed) }
                        .onFailure { feedback.storageError() }
                }
                val pair = config.initialSession?.pair
                if (config.operation.diagnostic && pair?.definitions === Definitions.eon) {
                    runCatching { recordings.sessionStore.blockEvidence(pair) }
                        .onSuccess { rows -> update { discovery.replaceHistory(pair, rows) } }
                        .onFailure { feedback.storageError() }
                }
            } finally {
                update { completeCapture(execution) }
            }
        }
        return Admission.Started
    }

    private fun completeCapture(run: CaptureExecution) {
        val current = run.session
        val config = current.options
        val op = config.operation
        recordings.publishFiles(run.files)
        current.stopService()
        dispatcher.complete(current)
        bluetooth.finishRecovery()
        if (!op.diagnostic) preview.window.endTrip()
        if (op.background) lastSession = current.endReason
        bluetooth.showStatus(current.endReason)
        discovery.publishEvidence(run)
        if (run.runner != null) vehicles.reload()
        if (op.diagnostic) {
            diagnostics.finished(run, recordings.sessions, bluetooth.connection != null)?.let(bluetooth::showStatus)
        }
        if (current.autoStopped || !visible || current.partial || !preview.ecuResponding) {
            bluetooth.disconnect()
            bluetooth.showStatus(current.endReason)
        } else preview.resetPreview()
    }

    fun stopRecording() { session?.stopRecording() }

    private fun cancelCapture() {
        bluetooth.cancelRecovery()
        bluetooth.showStatus("Finishing current request…")
        // Do not allow a blocked adapter write to hold a stopped trip open.
        val owner = session
        val current = bluetooth.connection
        main.postDelayed({
            if (current != null && bluetooth.connection === current &&
                session === owner && owner?.state == SessionState.STOPPING)
                bluetooth.linkFailed("Scanner request cancelled")
        }, 3000)
    }

}

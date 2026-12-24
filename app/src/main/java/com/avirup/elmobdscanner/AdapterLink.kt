package com.avirup.elmobdscanner

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class PairedAdapter(val label: String, val device: BluetoothDevice)

// The main thread owns the session. Closing the connection cancels blocking RFCOMM I/O.
class AdapterLink(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    internal var connection: ScannerConnection? = null
        private set
    var devices by mutableStateOf(emptyList<PairedAdapter>())
        private set
    var selected by mutableStateOf<PairedAdapter?>(null)
        private set
    var active by mutableStateOf(false)
        private set
    var needsAccess by mutableStateOf(false)
        private set
    var status by mutableStateOf("Disconnected")
        internal set
    var reply by mutableStateOf("")
        private set
    private val dispatcher: OperationDispatcher = OperationDispatcher(::admissionState, ::startOperation, ::reportDenial)
    private val session get() = dispatcher.active
    val recording get() = session != null
    val stopping get() = session?.stopping == true
    val pendingStart get() = dispatcher.pending != null
    internal val control: RecordingControl? get() = session?.takeIf { it.options.operation.background }
    private val recordings = RecordingRepository(context.applicationContext)
    val sessions get() = recordings.sessions
    val exportStatus get() = recordings.exportStatus
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    internal val diagnostics: DiagnosticsController = DiagnosticsController(history, dispatcher) { tuning?.pair }
    private val discovery: DiscoveryController = DiscoveryController(context, history, recordings, diagnostics, this)
    val report get() = discovery.report
    val transcript get() = discovery.transcript
    val scanning get() = discovery.scanning
    val targets get() = discovery.targets
    val saved get() = discovery.saved
    val protocol get() = discovery.protocol
    internal val tuning: TuneSession? get() = discovery.tuning
    internal val selectable get() = discovery.selectable
    internal val match get() = discovery.match
    internal val parkedPlan get() = discovery.parkedPlan
    internal val eon get() = discovery.eon
    internal fun parkedScope() = discovery.parkedScope()
    internal fun capabilityReport() = discovery.capabilityReport()
    internal fun forgetTuning() = discovery.forgetTuning()
    fun retryDiscovery() = discovery.retryDiscovery()

    internal val preview = LivePreview(discovery, dispatcher, this)
    internal val live get() = preview.live
    internal val window get() = preview.window
    internal val lastPreview get() = preview.lastPreview
    val engineRunning get() = preview.engineRunning
    val ecuResponding get() = preview.ecuResponding
    internal fun dashboardPreview(commands: Set<String>) = preview.dashboardPreview(commands)
    fun viewLive(enabled: Boolean) = preview.viewLive(enabled)

    var validCounts by mutableStateOf(emptyMap<String, Int>())
        private set
    var startedAt by mutableLongStateOf(0L)
        private set
    val scanExportStatus get() = recordings.scanExportStatus

    internal var visible = false
    internal val liveSession get() = control != null
    internal val reconnecting get() = session?.state == SessionState.RECOVERING
    internal var autoStart by mutableStateOf(history.getBoolean("autoStart", true))
    internal var compressLogs by mutableStateOf(history.getBoolean("compressLogs", true))
    internal var graceMinutes by mutableStateOf(history.getInt("graceMinutes", 2))
    internal var autoEnd by mutableStateOf(history.getBoolean("autoEnd", true))
    internal var quality by mutableStateOf("")
        private set
    internal var lastSession by mutableStateOf(history.getString("sessionResult", "").orEmpty())
        private set
    internal val sessionStore = recordings.sessionStore
    internal var recovery: CompletableFuture<Acquisition?>? = null
        private set
    val managingFiles get() = recordings.managingFiles

    init {
        recordings.recoverInterrupted { lastSession = it }
    }

    internal fun radioOff() {
        if (!liveSession || phoneOnlySession || connection == null) return
        linkFailed("Bluetooth switched off")
    }

    private fun dropTransport() {
        discovery.clearVehicle(disconnected = false)
        val old = connection
        connection = null
        active = false
        preview.transportLost()
        old?.close()
    }

    internal fun linkFailed(reason: String) {
        if (!liveSession) {
            disconnect(reason)
            return
        }
        dropTransport()
        status = reason
        recovery?.complete(null)
    }

    // The writer waits off the UI thread. The normal connect/scan path owns the
    // connection until fresh discovery succeeds. No second polling loop is started.
    private fun recover(stop: AtomicBoolean): Acquisition? {
        val until = SystemClock.elapsedRealtime() + 60_000L
        for (delay in listOf(1000L, 3000L, 6000L, 10000L)) {
            val attempt = CompletableFuture<Acquisition?>()
            main.post {
                if (session?.stop !== stop || stop.get()) return@post
                dropTransport()
                window.clear()
                preview.clearLive()
                recovery = attempt
                status = "Scanner interrupted · retrying"
                main.postDelayed({
                    if (recovery !== attempt || stop.get() || SystemClock.elapsedRealtime() >= until) return@postDelayed
                    connect()
                    if (connection == null) attempt.complete(null)
                }, delay)
            }
            while (!stop.get() && SystemClock.elapsedRealtime() < until && !attempt.isDone) Thread.sleep(100)
            val expired = SystemClock.elapsedRealtime() >= until
            val next = if (expired || stop.get()) null else attempt.getNow(null)
            main.post {
                if (recovery === attempt) {
                    recovery = null
                    if (next == null || stop.get()) dropTransport()
                }
            }
            if (stop.get() || expired) return null
            if (next != null) return next
        }
        return null
    }

    fun exportScan(destination: Uri) = recordings.exportScan(saved, destination)

    var bluetoothAvailable by mutableStateOf(true)
        private set
    var bluetoothOn by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    fun refresh() {
        needsAccess = Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (liveSession && (phoneOnlySession || !needsAccess)) return
        devices = emptyList()
        if (needsAccess) {
            disconnect()
            bluetoothOn = false
            status = "Allow Nearby devices to list paired adapters."
            return
        }
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            bluetoothAvailable = adapter != null
            bluetoothOn = adapter?.isEnabled == true
            if (!bluetoothOn) disconnect()
            status = when {
                adapter == null -> "Bluetooth unavailable on this phone."
                !adapter.isEnabled -> "Turn on Bluetooth in Settings."
                else -> {
                    devices = adapter.bondedDevices.map {
                        PairedAdapter("${it.name ?: "Unnamed"} · ${it.address.takeLast(5)}", it)
                    }.sortedBy { it.label }
                    if (active) return
                    val address = history.getString("scanner", null)
                    selected = devices.find { it.device.address == address }
                    if (devices.isEmpty()) "Pair the scanner in Bluetooth settings first."
                    else if (selected == null) "Choose the scanner paired with this phone."
                    else "Disconnected"
                }
            }
        } catch (_: SecurityException) {
            disconnect()
            bluetoothOn = false
            needsAccess = true
            status = "Check Nearby devices permission in App settings."
        }
    }

    fun select(adapter: PairedAdapter) {
        if (active || recording) return
        history.edit().putString("scanner", adapter.device.address).apply()
        failure = null
        selected = adapter
        preview.clearLive()
        reply = ""
        discovery.clearReport()
        status = "Ready to connect"
    }

    fun connect() {
        if (recording && (recovery == null || stopping)) return
        if (!liveSession) preview.arm()
        val device = selected?.device ?: return
        if (active) return
        failure = null
        reply = ""
        val link = try {
            ScannerConnection(device, recovering = recovery != null)
        } catch (_: SecurityException) {
            refresh()
            return
        } catch (_: IOException) {
            status = "Cannot open Bluetooth Classic. Check pairing and refresh."
            failure = status
            return
        }
        connection = link
        preview.clearLive()
        discovery.connecting()
        active = true
        status = "Connecting via Bluetooth Classic…"
        fun current(action: () -> Unit) {
            main.post { if (connection === link) action() }
        }
        link.open(
            connected = { current { status = "Connected · Waiting for ATI…" } },
            identified = { response ->
                val lines = response.raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val identity = lines.filterNot { it.equals("ATI", ignoreCase = true) }
                current {
                    reply = lines.joinToString("\n") + "\n>"
                    status = if (identity.isEmpty() || identity.any {
                        it.uppercase() in setOf("?", "ERROR", "NO DATA", "STOPPED", "OK")
                    }) "Connected · Identity unavailable" else "Connected · ATI received"
                    discovery.scan()
                }
            },
            failed = { reason -> current { linkFailed(reason) } }
        )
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
        history.edit().putInt("graceMinutes", graceMinutes).putBoolean("compressLogs", compressLogs).putBoolean("autoStart", autoStart).putBoolean("autoEnd", autoEnd)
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

    private fun admissionState() = AdmissionState(
        scanning = scanning,
        managingFiles = managingFiles,
        visible = visible,
        phoneInput = accelerometer || gyroscope || (gpsEnabled && locationGranted),
        needsAccess = needsAccess,
        connected = active && ecuResponding,
        targets = targets,
        guidedReady = diagnostics.cycle?.drive == "",
        paired = tuning != null,
        eon = eon,
        previewBusy = preview.pollBusy,
        storageAvailable = context.filesDir.usableSpace >= RecordingWriter.MIN_FREE_BYTES,
        locationGranted = locationGranted
    )

    internal fun reportDenial(reason: Refusal) {
        if (!recording && !pendingStart && !scanning) status = reason.message
        if (reason == Refusal.STORAGE || reason == Refusal.SERVICE) lastSession = reason.message
        if (visible) android.widget.Toast.makeText(context, reason.message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun startOperation(request: OperationRequest): Admission = when (request) {
        OperationRequest.Rediscover -> discovery.scan().also {
            if (it == Admission.Started) {
                lastScreen = request.screen
                lastTitle = request.title
            }
        }
        is CaptureOperation -> beginCapture(request)
    }

    private fun beginCapture(op: CaptureOperation): Admission {
        val phoneOnly = op == CaptureOperation.Phone
        if (phoneOnly && connection != null) disconnect()
        val background = op.background
        val useEon = !phoneOnly && eon
        val available = targets.sortedBy { if (it == 12 || it == 13) 0 else 1 }.map { "01" + hex(it) } + "ATRV"
        val scanner = selected?.label.orEmpty() + " · " + protocol
        val config = if (op.diagnostic) {
            diagnostics.options(op, available, discovery.advertisedPids.toSet(), scanner, tuning, useEon)
                .copy(protocolNumber=match?.protocol)
        } else {
            CaptureOptions(op, gpsEnabled && locationGranted, accelerometer, gyroscope, motionHz,
                compressLogs && (accelerometer || gyroscope), saveRaw, reconnectEnabled, autoEnd, graceMinutes,
                available, discovery.advertisedPids.toSet(), scanner, tuning.takeUnless { phoneOnly }, discovery.polling, null,
                ResearchPlan(activeBlocks, emptyList()), useEon, false)
        }
        val fuel = if (config.marked || background && useEon) FuelEngine(context.fuelConfig()) else null
        val current = RecordingSession(context, config, recordings, ::cancelCapture, ::radioOff) {
            diagnostics.progress?.headline(SystemClock.elapsedRealtime()) ?: status
        }
        val lease = if (phoneOnly) null else connection?.acquire(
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
            window.clear()
        } else {
            window.startTrip()
            config.cachedReadings.filter { it.command !in window.signals }.forEach(window::accept)
        }
        status = "Starting ${op.title}…"
        recordings.clearExportStatus()
        fun update(action: () -> Unit) {
            main.post { if (session === current) action() }
        }
        val feedback = CaptureFeedback(
            status = { message -> update { if (!stopping) status = message } },
            count = { update { requestCount++ } },
            size = { bytes, summary -> update { sessionBytes = bytes; quality = summary } },
            sample = { tx, derived -> update {
                if (op.diagnostic) diagnostics.window.accept(tx) else {
                    window.accept(tx)
                    derived.forEach(window::accept)
                    preview.recorded(tx)
                    if (tx.received) validCounts = validCounts + (tx.command to (validCounts.getOrDefault(tx.command, 0) + 1))
                }
            } },
            sensors = { message -> update { phoneStatus = message } },
            progress = { progress -> update { diagnostics.updateProgress(progress) } },
            gap = { update { dropTransport(); window.clear(); preview.clearLive() } },
            storageError = { update { discovery.storageFailed() } }
        )
        val initial = lease?.let { Acquisition(it, config.commands, config.initialSession, config.initialMemory) }
        val execution = CaptureExecution(current, feedback, fuel, Observations(config.initialSession?.pair?.ecu,
            if (config.operation == CaptureOperation.Trip) discovery.evidence else emptyMap()),
            discovery.store, ::recover) { preview.dashboardMetrics }
        thread(name = "ELM-capture") {
            try {
                execution.execute(initial)
                val pair = config.initialSession?.pair
                if (config.operation.diagnostic && pair?.definitions === Definitions.eon) {
                    runCatching { sessionStore.blockEvidence(pair) }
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
        recovery = null
        if (!op.diagnostic) window.endTrip()
        if (op.background) lastSession = current.endReason
        status = current.endReason
        discovery.publish(run)
        if (op.diagnostic) diagnostics.finished(run, sessions, connection != null)?.let { status = it }
        if (current.autoStopped || !visible || current.partial || !ecuResponding) {
            disconnect()
            status = current.endReason
        } else preview.resetPreview()
    }

    fun stopRecording() { session?.stopRecording() }

    private fun cancelCapture() {
        recovery?.let {
            it.complete(null)
            recovery = null
            dropTransport()
        }
        status = "Finishing current request…"
        // Do not allow a blocked adapter write to hold a stopped trip open.
        val owner = session
        val current = connection
        main.postDelayed({
            if (current != null && connection === current && session === owner && owner?.state == SessionState.STOPPING)
                linkFailed("Scanner request cancelled")
        }, 3000)
    }

    internal fun recordingResult(name: String) = recordings.recordingResult(name)
    internal fun analyse(name: String, settings: TripSettings, done: (String) -> Unit) =
        recordings.analyse(name, settings, done)
    internal fun readReport(name: String, raw: Boolean) = recordings.readReport(name, raw)
    fun canFilter(name: String) = recordings.canFilter(name)
    internal fun exportParts(name: String, filtered: Boolean = false) = recordings.exportParts(name, filtered)
    internal fun clearExportStatus() = recordings.clearExportStatus()
    internal fun export(files: List<File>, destination: Uri, numericOnly: Boolean = false) =
        recordings.export(files, destination, numericOnly)

    internal fun deleteRecording(name: String, done: (Boolean) -> Unit) {
        deleteRecordings(setOf(name), false) { done(name in it) }
    }

    internal fun deleteRecordings(names: Set<String>, motionOnly: Boolean, done: (Set<String>) -> Unit) {
        if (recording || pendingStart) {
            done(emptySet())
            return
        }
        recordings.deleteRecordings(names, motionOnly) { completed, removed ->
            discovery.filesRemoved(removed)
            diagnostics.filesRemoved(removed, if (motionOnly) emptySet() else completed)
            done(completed)
        }
    }

    fun disconnect(message: String = "Disconnected") {
        if (recording) {
            stopRecording()
            dropTransport()
            status = message
            return
        }
        val old = connection ?: return
        discovery.clearVehicle(disconnected = true)
        failure = message.takeUnless { it == "Disconnected" }
        preview.disconnected()
        connection = null
        active = false
        status = message
        old.close()
    }
}

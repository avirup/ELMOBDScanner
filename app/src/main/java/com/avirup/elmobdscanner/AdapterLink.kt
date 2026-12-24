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

    private val capture: CaptureController = CaptureController(
        context, history, recordings, dispatcher, diagnostics, discovery, preview, this
    )
    private fun admissionState() = capture.admissionState()
    private fun startOperation(request: OperationRequest) = capture.startOperation(request)
    internal fun reportDenial(reason: Refusal) = capture.reportDenial(reason)

    val recording get() = capture.recording
    val stopping get() = capture.stopping
    val pendingStart get() = capture.pendingStart
    internal val control get() = capture.control
    internal val liveSession get() = capture.liveSession
    internal val reconnecting get() = capture.reconnecting
    internal val phoneOnlySession get() = capture.phoneOnlySession
    val validCounts get() = capture.validCounts
    val startedAt get() = capture.startedAt
    internal val quality get() = capture.quality
    internal val lastSession get() = capture.lastSession
    val taskScreen get() = capture.taskScreen
    val taskTitle get() = capture.taskTitle
    val requestCount get() = capture.requestCount
    val markedTest get() = capture.markedTest
    internal val markers get() = capture.markers
    internal val userMarkerCount get() = capture.userMarkerCount
    val sessionBytes get() = capture.sessionBytes
    val hasPhoneInput get() = capture.hasPhoneInput
    val phoneStatus get() = capture.phoneStatus

    internal var visible by capture::visible
    internal var autoStart by capture::autoStart
    internal var compressLogs by capture::compressLogs
    internal var graceMinutes by capture::graceMinutes
    internal var autoEnd by capture::autoEnd
    var vehicleEnabled by capture::vehicleEnabled
    var reconnectEnabled by capture::reconnectEnabled
    var gpsEnabled by capture::gpsEnabled
    var accelerometer by capture::accelerometer
    var motionHz by capture::motionHz
    var gyroscope by capture::gyroscope
    var saveRaw by capture::saveRaw

    internal fun mark(label: String) = capture.mark(label)
    fun saveOptions() = capture.saveOptions()
    fun startRecording() = capture.startRecording()
    fun stopRecording() = capture.stopRecording()

    val scanExportStatus get() = recordings.scanExportStatus

    internal val sessionStore = recordings.sessionStore
    internal var recovery: CompletableFuture<Acquisition?>? = null
        private set
    val managingFiles get() = recordings.managingFiles

    internal fun finishRecovery() { recovery = null }

    internal fun cancelRecovery() {
        recovery?.let {
            it.complete(null)
            recovery = null
            dropTransport()
        }
    }

    internal fun radioOff() {
        if (!liveSession || phoneOnlySession || connection == null) return
        linkFailed("Bluetooth switched off")
    }

    internal fun dropTransport() {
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
    internal fun recover(stop: AtomicBoolean): Acquisition? {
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

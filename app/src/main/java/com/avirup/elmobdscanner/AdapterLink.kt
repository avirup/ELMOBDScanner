package com.avirup.elmobdscanner

import android.content.Context
import android.net.Uri
import java.io.File

// Stable entry point for screens and the recording service. The callbacks below
// bind the application-scoped controllers without starting any work here.
class AdapterLink(context: Context) {
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    private val recordings = RecordingRepository(context.applicationContext)
    private val dispatcher: OperationDispatcher =
        OperationDispatcher(::admissionState, ::startOperation, ::reportDenial)
    internal val diagnostics: DiagnosticsController = DiagnosticsController(history, dispatcher) { tuning?.pair }
    internal val vehicles = VehicleTests(context)
    internal val garages get() = vehicles.garages
    private val discovery = DiscoveryController(context, history, recordings, diagnostics, dispatcher, vehicles)
    private val bluetooth = ConnectionController(context, history, dispatcher, discovery, ::livePreview)
    private val preview = LivePreview(discovery, dispatcher, bluetooth, recordings, ::autoStartEnabled) {
        garages.unconfirmed && !garages.postponed
    }
    private val capture = CaptureController(
        context, history, recordings, dispatcher, diagnostics, discovery, preview, bluetooth, vehicles, garages
    )

    init {
        garages.changed = {
            discovery.carChanged(preview)
            vehicles.refresh()
        }
    }

    // The vehicle stays the same during a trip or test, or while one waits to start.
    internal val choiceLocked get() = recording || pendingStart

    private fun livePreview(): LivePreview = preview
    private fun autoStartEnabled(): Boolean = capture.autoStartEnabled
    private fun admissionState() = capture.admissionState()
    private fun startOperation(request: OperationRequest) = capture.startOperation(request)
    private fun reportDenial(reason: Refusal) = capture.reportDenial(reason)

    val devices get() = bluetooth.devices
    val selected get() = bluetooth.selected
    val active get() = bluetooth.active
    val needsAccess get() = bluetooth.needsAccess
    val status get() = bluetooth.status
    val reply get() = bluetooth.reply
    val bluetoothAvailable get() = bluetooth.bluetoothAvailable
    val bluetoothOn get() = bluetooth.bluetoothOn
    val failure get() = bluetooth.failure

    fun refresh() = bluetooth.refresh()
    fun select(adapter: PairedAdapter) = bluetooth.select(adapter)
    fun connect() = bluetooth.connect()
    fun disconnect(message: String = "Disconnected") = bluetooth.disconnect(message)
    internal fun radioOff() = bluetooth.radioOff()

    val report get() = discovery.report
    val transcript get() = discovery.transcript
    val scanning get() = discovery.scanning
    val targets get() = discovery.targets
    val saved get() = discovery.saved
    val protocol get() = discovery.protocol
    internal val tuning: TuneSession? get() = discovery.tuning
    internal val selectable get() = discovery.selectable
    internal val match get() = discovery.match
    internal fun capabilityReport() = discovery.capabilityReport()
    internal fun forgetTuning() = discovery.forgetTuning(bluetooth, preview)
    fun retryDiscovery() = discovery.retryDiscovery(bluetooth, preview)

    internal val live get() = preview.live
    internal val window get() = preview.window
    internal val lastPreview get() = preview.lastPreview
    val engineRunning get() = preview.engineRunning
    val ecuResponding get() = preview.ecuResponding
    internal fun dashboardPreview(commands: Set<String>) = preview.dashboardPreview(commands)
    fun viewLive(enabled: Boolean) = preview.viewLive(enabled)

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

    val sessions get() = recordings.sessions
    val exportStatus get() = recordings.exportStatus
    val scanExportStatus get() = recordings.scanExportStatus
    internal val sessionStore = recordings.sessionStore
    val managingFiles get() = recordings.managingFiles

    // Files from before Alpha 30H3. Null when there are none.
    internal val oldFiles get() = recordings.oldFiles
    internal val oldStatus get() = recordings.oldStatus
    internal fun saveOldFiles(destination: Uri) {
        if (!recording && !pendingStart) recordings.saveOld(destination)
    }
    internal fun deleteOldFiles() {
        if (!recording && !pendingStart) recordings.deleteOld { gone ->
            vehicles.recordingsRemoved(gone)
            diagnostics.filesRemoved(gone,gone)
        }
    }

    fun exportScan(destination: Uri) = recordings.exportScan(saved, destination)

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
            if (!motionOnly) vehicles.recordingsRemoved(completed)
            diagnostics.filesRemoved(removed, if (motionOnly) emptySet() else completed)
            done(completed)
        }
    }
}

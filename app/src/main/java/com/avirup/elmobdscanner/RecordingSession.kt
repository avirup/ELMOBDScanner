package com.avirup.elmobdscanner

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal interface RecordingControl {
    val token: String
    val phoneOnly: Boolean
    val gps: Boolean
    val stopping: Boolean
    val notification: String
    fun stopRecording()
    fun serviceReady()
    fun serviceFailed()
    fun radioOff()
}

internal enum class SessionState { STARTING, RUNNING, RECOVERING, STOPPING, FINALIZING, COMPLETED, PARTIAL, FAILED }

// One instance per accepted operation. Only the worker finalizes. All stop sources
// signal the same token, including a notification delivered during reconnection.
internal class RecordingSession(
    private val context: Context,
    val options: CaptureOptions,
    // Empty when the car is not known to be the chosen one.
    val profile: String,
    val recordings: RecordingRepository,
    private val onStop: () -> Unit,
    private val onRadioOff: () -> Unit,
    private val headline: () -> String
) : RecordingControl {
    override val token = UUID.randomUUID().toString()
    override val phoneOnly = options.phoneOnly
    override val gps = options.gps
    override val notification get() = if (state == SessionState.RECOVERING) "Scanner interrupted · retrying" else headline()
    private val intent = Intent(context, RecordingService::class.java).putExtra("token", token)
        .putExtra("phoneOnly", phoneOnly).putExtra("gps", gps)
    val clock = CaptureClock(SystemClock.elapsedRealtime(), java.time.Instant.now())
    val output = RecordingWriter(recordings.logs, recordings.reports, clock, options)
    val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    val sessionStore = recordings.sessionStore
    val stop = AtomicBoolean()
    private val finishing = AtomicBoolean()
    var state by mutableStateOf(SessionState.STARTING)
        private set
    override val stopping get() = when (state) {
        SessionState.STARTING, SessionState.RUNNING, SessionState.RECOVERING -> stop.get()
        else -> true
    }
    val events = if (options.operation.background || options.marked) MarkerLog(clock) else null
    var recorder: PhoneRecorder? = null
        private set
    var name = ""
        private set
    var endReason = "Recording saved"
    var autoStopped = false
    var gaps = 0
    var partial = false
    @Volatile private var serviceError = false

    fun startService() {
        if (options.operation.background) context.startForegroundService(intent)
    }

    private var serviceRunning = false
    override fun serviceReady() { serviceRunning = true }

    // Android closes the app if a service is stopped before its notification is up.
    // Until then the service stops itself, because its session is no longer current.
    fun stopService() {
        if (serviceRunning) runCatching { context.stopService(intent) }
    }

    @Synchronized fun transition(next: SessionState) {
        if (!stopping) state = next
    }

    @Synchronized override fun stopRecording() {
        if (finishing.get() || !stop.compareAndSet(false, true)) return
        state = SessionState.STOPPING
        onStop()
    }

    override fun radioOff() = onRadioOff()
    override fun serviceFailed() {
        serviceError = true
        stopRecording()
    }

    fun open() {
        output.create()
        name = output.file.name
        if (!history.edit().putString("openLog", name).commit())
            throw IOException("Cannot checkpoint recording")
    }

    fun startSensors(message: (String) -> Unit) = with(options) {
        if (gps || accel || gyro) {
            val sensors = PhoneRecorder(context, recordings.logs, output.sensorPrefix, clock, message)
            recorder = sensors
            sensors.start(gps, accel, gyro, motionHz)
            if (phoneOnly && !sensors.available) {
                endReason = "No selected phone sensor available"
                partial = true
                stop.set(true)
            }
        }
        transition(SessionState.RUNNING)
    }

    @Synchronized private fun beginFinalization(): Boolean {
        if (!finishing.compareAndSet(false, true)) return false
        state = SessionState.FINALIZING
        return true
    }

    fun finalizeCapture(release: () -> Unit, saveReports: () -> Unit) {
        if (!beginFinalization()) return
        fun finishPart(reason: String, action: () -> Unit) {
            runCatching(action).onFailure {
                partial = true
                endReason += " · $reason"
            }
        }
        finishPart("incomplete phone data") {
            recorder?.let { sensors ->
                try { sensors.finish() } finally { sensors.close() }
                if (sensors.failed) throw IOException()
            }
        }
        finishPart("incomplete event log") { events?.drain(output.eventCsv) }
        finishPart("scanner settings unavailable", release)
        finishPart("file close failed") { output.close() }
        if (serviceError) {
            partial = true
            endReason = "Recording interrupted · background service stopped"
        }
        if (name.isNotEmpty()) {
            if (partial) finishPart("CSV recovery failed") { recordings.repair(name) }
            finishPart("incomplete report", saveReports)
            if (options.compress && !partial) finishPart("motion compression failed") {
                endReason += output.compress(context.cacheDir)
            }
        }
    }

    fun publishOutcome(files: List<String>, misses: Int, attempts: Int) {
        state = when {
            name !in files -> SessionState.FAILED
            partial -> SessionState.PARTIAL
            else -> SessionState.COMPLETED
        }
        val edit = history.edit()
        if (name.isNotEmpty() && history.getString("openLog", null) == name) edit.remove("openLog")
        if (options.operation.background) edit.putString("sessionResult", endReason)
        if (name in files) edit.putString("result:$name", if (phoneOnly || !options.operation.background) endReason
            else "$endReason · $misses/$attempts OBD requests missing")
        edit.commit()
    }
}

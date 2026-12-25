package com.avirup.elmobdscanner

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException

internal class LivePreview(
    private val discovery: DiscoveryController,
    private val dispatcher: OperationDispatcher,
    private val bluetooth: ConnectionController,
    private val recordings: RecordingRepository,
    private val autoStartEnabled: () -> Boolean,
    // A question about the car waits until speed is known to be zero.
    private val askSpeed: () -> Boolean
) {
    private val main = Handler(Looper.getMainLooper())
    internal var live by mutableStateOf(emptyMap<String, Transaction>())
        private set
    var engineRunning by mutableStateOf<Boolean?>(null)
        private set
    var ecuResponding by mutableStateOf(false)
        private set
    private var runningSamples = 0
    private var autoArmed = true

    // The launcher and the live viewer share a single serial request slot.
    // A pending recording takes ownership only after its previous prompt arrives.
    private val reader = java.util.concurrent.Executors.newSingleThreadExecutor()
    internal var pollBusy = false
        private set
    private var preview: TunedSchedule? = null
    private var previewStats: AcquisitionStats? = null
    internal var lastPreview by mutableStateOf("")
        private set
    private var viewing = false
    private val heartbeat = Runnable { pollOnce() }
    internal val window = LiveWindow()

    fun clearLive() { live = emptyMap() }

    fun recorded(tx: Transaction) {
        updateEngine(tx)
        live = live + (tx.command to tx)
    }

    fun arm() {
        autoArmed = true
        runningSamples = 0
    }

    fun captureStarted() {
        main.removeCallbacks(heartbeat)
        preview = null
        autoArmed = false
        runningSamples = 0
    }

    fun transportLost() {
        afterCheck = null
        engineRunning = null
        ecuResponding = false
        main.removeCallbacks(heartbeat)
    }

    fun disconnected() {
        transportLost()
        missingRpm = 0
        pollBusy = false
        dispatcher.cancelPending()
        preview = null
        window.clear()
    }

    internal fun prepareDiscovery() {
        main.removeCallbacks(heartbeat)
        ecuResponding = false
        engineRunning = null
        missingRpm = 0
        live = emptyMap()
    }

    internal fun discoveryReady() {
        ecuResponding = true
        resetPreview()
    }

    @Volatile var dashboardMetrics = emptySet<String>()
        private set

    internal fun dashboardPreview(commands: Set<String>) {
        if (commands == dashboardMetrics) return
        dashboardMetrics = commands
    }

    fun viewLive(enabled: Boolean) {
        if (!enabled) dashboardMetrics = emptySet()
        if (!enabled) runningSamples = 0
        viewing = enabled
        if (enabled && autoStartEnabled() && !bluetooth.active &&
            dispatcher.active?.options?.operation?.background != true && !bluetooth.needsAccess &&
            bluetooth.bluetoothOn && bluetooth.selected != null) bluetooth.connect()
        if (!dispatcher.occupied) resetPreview()
    }

    internal fun resetPreview() {
        main.removeCallbacks(heartbeat)
        preview = null
        previewStats?.let { lastPreview = it.report() }
        previewStats = null
        if (dispatcher.active != null || discovery.scanning) return
        if (!ecuResponding) {
            if (silent) main.postDelayed(heartbeat, silentDelay)
            return
        }
        if (viewing) {
            previewStats = AcquisitionStats(criticalPids.filter { it.drop(2).toInt(16) in discovery.targets })
            val commands = discovery.targets.map { "01" + hex(it) } + "ATRV"
            preview = TunedSchedule(commands, discovery.tuning, discovery.polling) { dashboardMetrics }
            discovery.polling.snapshots.values.filter { it.command !in window.signals }.forEach(window::accept)
        }
        if (viewing || 12 in discovery.targets || askSpeed()) main.post(heartbeat)
    }

    private var missingRpm = 0
    private var turn = 0

    // The ECU answered on this connection and then stopped, usually because the ignition is off.
    // The scanner takes its power from the car's socket, so the car cannot change while it stays connected.
    private val silent get() = missingRpm >= 3 && 12 in discovery.targets
    private val silentDelay get() = if (missingRpm < 20) 3000L else 10_000L
    internal val checkingSilent get() = pollBusy && !ecuResponding
    private var afterCheck: (() -> Unit)? = null
    internal fun afterCheck(action: () -> Unit) { afterCheck = action }

    private fun updateEngine(tx: Transaction) {
        discovery.updateAvailability(tx)
        if (tx.command != "010C") return
        engineRunning = tx.samples.firstOrNull { it.quality == "valid" }
            ?.value?.toDoubleOrNull()?.let { it > 0 }
        if (engineRunning == null) missingRpm++ else missingRpm = 0
        ecuResponding = missingRpm < 3
        val session = dispatcher.active
        if (!ecuResponding && session != null && !session.options.operation.background && !session.stopping)
            session.stopRecording()
        if (!dispatcher.occupied && autoStartEnabled() && autoArmed && viewing) {
            val rpm = tx.samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull()
            runningSamples = if (rpm != null && rpm >= 450) runningSamples + 1 else 0
            if (runningSamples >= 2 && !recordings.managingFiles) dispatcher.request(CaptureOperation.Trip)
        }
    }

    private fun pollOnce() {
        val link = bluetooth.connection ?: return
        if (discovery.scanning || dispatcher.active != null || pollBusy || !ecuResponding && !silent) return
        val waking = !ecuResponding
        val plan = preview.takeUnless { waking }
        val start = SystemClock.elapsedRealtime()
        val asking = !waking && plan == null && 13 in discovery.targets && askSpeed()
        val command = if (plan == null) {
            if (12 !in discovery.targets && !asking) return
            if (asking && (turn++ % 3 != 0 || 12 !in discovery.targets)) "010D" else "010C"
        } else plan.next(start) ?: run { main.postDelayed(heartbeat, 250); return }
        val lease = link.acquire(ScannerOwner.PREVIEW) ?: return
        pollBusy = true
        val session = discovery.tuning
        val fast = plan != null && session != null
        // A scanner that restarted has lost its headers. Check those before trusting the reply.
        val strict = fast || waking && session != null
        val previewAccess = Acquisition(lease, emptyList(), session, discovery.polling)
        reader.execute {
            var timedOut = false
            val tx = try {
                previewAccess.configure(fast)
                val reply = lease.exchange(command, if (waking) 35_000 else 5_000)
                Transaction(command, reply.sentMs, reply.receivedMs, "${reply.raw}>",
                    if (strict && command.startsWith("01")) decodeCan(command, reply.raw, session!!.pair.ecu, true)
                    else readings(command, reply.raw))
            } catch (e: IOException) {
                timedOut = (e as? ScannerTimeout)?.command == command
                null
            } finally {
                lease.release()
            }
            main.post {
                // The timeout also closes the connection. Record it whichever callback runs first.
                if (timedOut && fast) session?.timedOut(command)
                if (bluetooth.connection !== link) return@post
                pollBusy = false
                val retry = afterCheck
                afterCheck = null
                if (tx == null) {
                    bluetooth.disconnect("Scanner timed out. Reconnect to try again.")
                    return@post
                }
                val parts = if (!tx.received && members(command).size>1) emptyList() else tx.logical()
                if (plan!=null && plan===preview) previewStats?.add(tx)
                plan?.accept(tx)
                for (part in parts) updateEngine(part)
                if (waking && ecuResponding) discovery.polling.awake()
                if (dispatcher.active != null) return@post
                if (plan != null && preview === plan || plan == null && command == "010D") parts.forEach(window::preview)
                if (dispatcher.pending != null) {
                    if (dispatcher.previewFinished() is Admission.Denied) resetPreview()
                } else if (waking && ecuResponding) {
                    resetPreview()
                } else if (retry != null) {
                    retry()
                } else {
                    main.postDelayed(heartbeat, if (!ecuResponding) silentDelay else if (viewing) 15L
                        else if (askSpeed()) 700L else 3000L)
                }
            }
        }
    }

}

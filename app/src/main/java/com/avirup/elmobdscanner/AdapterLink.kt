package com.avirup.elmobdscanner

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.io.File
import android.net.Uri
import java.util.concurrent.atomic.AtomicBoolean
import android.os.SystemClock
import kotlin.concurrent.thread

data class PairedAdapter(val label: String, val device: BluetoothDevice)

// The main thread owns the session. Closing the connection cancels blocking RFCOMM I/O.
class AdapterLink(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var connection: ScannerConnection? = null
    var devices by mutableStateOf(emptyList<PairedAdapter>())
        private set
    var selected by mutableStateOf<PairedAdapter?>(null)
        private set
    var active by mutableStateOf(false)
        private set
    var needsAccess by mutableStateOf(false)
        private set
    var status by mutableStateOf("Disconnected")
        private set
    var reply by mutableStateOf("")
        private set
    var report by mutableStateOf("")
        private set
    var transcript by mutableStateOf("")
        private set
    var scanning by mutableStateOf(false)
        private set
    var targets by mutableStateOf(emptyList<Int>())
        private set
    private val dispatcher: OperationDispatcher = OperationDispatcher(::admissionState, ::startOperation, ::reportDenial)
    private val session get() = dispatcher.active
    val recording get() = session != null
    val stopping get() = session?.stopping == true
    val pendingStart get() = dispatcher.pending != null
    internal val control: RecordingControl? get() = session?.takeIf { it.options.operation.background }
    internal var live by mutableStateOf(emptyMap<String, Transaction>())
        private set
    private val recordings = RecordingRepository(context.applicationContext)
    val sessions get() = recordings.sessions
    val exportStatus get() = recordings.exportStatus
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    internal val diagnostics: DiagnosticsController = DiagnosticsController(history, dispatcher) { tuning?.pair }
    var validCounts by mutableStateOf(emptyMap<String, Int>())
        private set
    var startedAt by mutableLongStateOf(0L)
        private set
    val scanExportStatus get() = recordings.scanExportStatus
    var saved by mutableStateOf(history.getString("last", "").orEmpty()
        .replace("Protocol: AUTO, (A6)", "Protocol: $CAN_6 (A6)"))
        private set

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
    private var runningSamples = 0
    private var autoArmed = true
    internal var tuning by mutableStateOf<TuneSession?>(null)
        private set
    internal val sessionStore = recordings.sessionStore
    private val store = CapabilityStore(context.applicationContext)
    private var storageError by mutableStateOf(false)
    private var legacyEvidence by mutableStateOf(emptyMap<String,Evidence>())
    private var evidence by mutableStateOf(emptyMap<String,Evidence>())
    private var excluded by mutableStateOf(emptySet<String>())
    private val noData = mutableMapOf<String,Int>()
    internal val selectable get() = targets.filter { "01"+hex(it) !in excluded }
    internal val eon get() = tuning?.pair?.definitions === Definitions.eon
    internal fun capabilityReport() = buildString {
        val pair = tuning?.pair
        appendLine("Definitions · ${pair?.definitions?.id ?: "obd"}")
        if (pair != null) {
            appendLine("CAN ${pair.bus} · ECU ${pair.ecu} · ${pair.calibration ?: "unknown calibration"}")
            appendLine("Adapter · ${pair.firmware}")
        }
        if (storageError) appendLine("Capability storage unavailable · results may be temporary")
        if (pair?.key == null) appendLine("Connection only · no verified pairing")
        appendLine("Advertised · " + advertisedPids.sorted().joinToString { "01"+hex(it) })
        tuning?.tune?.let { appendLine("Polling · ${it.summary}") }
        val grouped = evidence.filter { (cmd,e) ->
            cmd.startsWith("01") && cmd.length > 4 && e.outcome == "validated"
        }.keys.flatMap(::members).toSet()
        val catalogue = measurements.filterKeys { key ->
            key == "ATRV" || key.drop(2).toInt(16) in advertisedPids
        }
        appendLine("A · Standard readings")
        catalogue.forEach { (cmd,m) ->
            val state = when {
                cmd in excluded -> "unavailable"
                evidence[cmd]?.outcome == "validated" -> "validated"
                cmd in grouped -> "validated in group"
                else -> "unconfirmed"
            }
            appendLine("$cmd · ${m.displayName} · $state")
        }
        if (eon) {
            appendLine("B · Eon comparison alternatives")
            Definitions.eon.definitions.filter { it.confidence == Confidence.VerifiedProprietary }
                .forEach { appendLine("${it.request} · ${it.label}") }
        }
        appendLine("C · Calculated readings")
        calculated.values.filter { catalogue.keys.containsAll(it.dependencies) }.forEach {
            appendLine("${it.label} · ${it.formula}")
        }
        if (legacyEvidence.isNotEmpty()) {
            appendLine("Earlier request summaries · source unknown")
            for ((cmd,e) in legacyEvidence.toSortedMap())
                appendLine("$cmd · ${e.outcome} · ${e.successes}/${e.checks}")
        }
        appendLine("Ordinary request history")
        appendLine("Last result · successful checks / total · mean and maximum latency")
        for ((cmd,e) in evidence.toSortedMap()) {
            val state = if (cmd in excluded) "unavailable" else e.outcome
            appendLine("$cmd · $state · ${e.successes}/${e.checks} · ${e.elapsed/e.checks} ms mean · ${e.worstMs} ms max")
            appendLine(java.util.Date(e.checked).toString())
        }
    }
    private var advertisedPids = emptySet<Int>()
    internal fun forgetTuning() {
        if (!recording && !pendingStart && !pollBusy && !scanning) {
            tuning?.save(null)
            polling.rejected.clear()
            tuning?.memory?.rejected?.clear()
            status = "Default polling restored"
            resetPreview()
        }
    }
    private var polling = PollMemory()
    // Serialize optimizer checkpoints and reconnect reads without blocking the UI.
    private val planIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun makeSession(pair: Pairing, ids: Set<String>): TuneSession {
        val key = pair.key
        val plan = if (key != null && "010C" in ids && "010D" in ids) {
            planIo.submit<Tune?> {
                val text = store.loadPlan(key,history.getString(key,null))
                history.edit().remove(key).apply()
                Tune.parse(text,ids,pair.ecu)
            }.get()
        } else null
        return TuneSession(pair,plan) { value ->
            if (key != null) planIo.execute {
                runCatching { store.savePlan(key,value) }.onFailure { main.post { storageError = true } }
            }
        }
    }
    private var recovery: CompletableFuture<Acquisition?>? = null
    val managingFiles get() = recordings.managingFiles

    init {
        recordings.recoverInterrupted { lastSession = it }
    }

    internal fun radioOff() {
        if (!liveSession || phoneOnlySession || connection == null) return
        linkFailed("Bluetooth switched off")
    }

    private fun dropTransport() {
        tuning = null
        val old = connection
        connection = null
        scanning = false
        active = false
        engineRunning = null
        ecuResponding = false
        targets = emptyList()
        main.removeCallbacks(heartbeat)
        old?.close()
    }

    private fun linkFailed(reason: String) {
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
                live = emptyMap()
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
    var engineRunning by mutableStateOf<Boolean?>(null)
        private set
    var ecuResponding by mutableStateOf(false)
        private set
    var protocol by mutableStateOf("")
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
        live = emptyMap()
        reply = ""
        report = ""
        transcript = ""
        status = "Ready to connect"
    }

    fun connect() {
        if (recording && (recovery == null || stopping)) return
        if (!liveSession) { autoArmed = true; runningSamples = 0 }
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
        targets = emptyList()
        live = emptyMap()
        report = ""
        transcript = ""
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
                    scan()
                }
            },
            failed = { reason -> current { linkFailed(reason) } }
        )
    }

    fun retryDiscovery() {
        if (pendingStart) return reportDenial(Refusal.PENDING)
        val result = scan()
        if (result is Admission.Denied) reportDenial(result.reason)
    }

    private fun scan(): Admission {
        val link = connection ?: return Admission.Denied(Refusal.CONNECTION)
        if (reply.isBlank() || scanning || (recording && recovery == null) || pollBusy)
            return Admission.Denied(Refusal.LEASE)
        val lease = link.acquire(ScannerOwner.DISCOVERY) ?: return Admission.Denied(Refusal.LEASE)
        main.removeCallbacks(heartbeat)
        ecuResponding = false
        engineRunning = null
        missingRpm = 0
        protocol = ""
        targets = emptyList()
        recordings.clearScanExportStatus()
        live = emptyMap()
        tuning = null
        val address = selected?.device?.address.orEmpty()
        scanning = true
        report = ""
        transcript = ""
        thread(name = "ELM-discovery") {
            val log = StringBuilder()
            fun update(action: () -> Unit) {
                main.post { if (connection === link) action() }
            }
            try {
                val advertised = linkedSetOf<Int>()
                val maps = linkedMapOf<String,String>()
                var firmware = ""
                var bus = ""
                fun exchange(command: String, privateId: Boolean = false): String {
                    update { status = "Reading $command…" }
                    val response = lease.exchange(command, if (command == "0100") 35_000 else 10_000)
                    val raw = response.raw
                    val elapsed = response.latencyMs
                    if (privateId) return raw
                    when (command) {
                        "ATI" -> firmware = raw
                        "ATDPN" -> bus = raw
                        else -> if (command.startsWith("01")) maps[command] = raw
                    }
                    log.append("$command · $elapsed ms\n$raw>\n\n")
                    val snapshot = log.toString()
                    update { transcript = snapshot }
                    return raw
                }
                val summary = discover(advertised) { exchange(it) }
                val ids = advertised.map { id -> "01"+hex(id) }.toSet()
                val pair = Pairing.identify(if (BuildConfig.DIAGNOSTICS) address else "",firmware,bus,maps) { exchange(it,true) }
                lease.release()
                var failed = false
                val prior = if (pair != null && BuildConfig.DIAGNOSTICS) runCatching {
                    store.connect(pair,ids)
                }.onFailure { failed = true }.getOrNull().orEmpty() else emptyMap()
                val legacy = if (BuildConfig.DIAGNOSTICS && pair?.key != null)
                    runCatching { store.legacySummaries(pair.key) }.onFailure { failed = true }
                        .getOrNull().orEmpty() else emptyMap()
                val session = pair?.let {
                    runCatching { makeSession(it,ids) }.getOrElse { _ ->
                        failed = true
                        TuneSession(it,null) {}
                    }
                }
                val memory = session?.memory ?: PollMemory()
                memory.restore(prior)
                // An optimizer checkpoint takes precedence over earlier failed
                // trials of the same command with other timing settings.
                session?.tune?.let(memory::verified)
                update {
                    window.clear()
                    storageError = failed
                    polling = memory
                    legacyEvidence = legacy
                    evidence = prior
                    noData.clear()
                    excluded = prior.filterValues { it.unsupported }.keys
                    tuning=session
                    advertisedPids = advertised.toSet()
                    diagnostics.restore(session?.pair?.key, sessions)
                    scanning = false
                    status = "Connected · Discovery finished"
                    report = summary
                    targets = advertised.filter { it in names }
                    if (advertised.isNotEmpty()) {
                        protocol = summary.lineSequence().first().removePrefix("Protocol: ")
                        ecuResponding = true
                        resetPreview()
                        saved = "${java.util.Date()} · ${selected?.label}\n$summary\n\n$transcript"
                        history.edit().putString("last", saved).apply()
                        recordings.clearScanExportStatus()
                    } else status = "No support map · Previous saved report retained"
                    recovery?.let { attempt ->
                        if (targets.isEmpty()) attempt.complete(null)
                        else attempt.complete(link.acquire(ScannerOwner.RECORDING)?.let {
                            Acquisition(it, targets.map { pid -> "01" + hex(pid) } + "ATRV", session, memory)
                        })
                    }
                }
            } catch (e: IOException) {
                update { linkFailed("Scan stopped: ${e.message}. Reconnect to retry.") }
            } catch (_: SecurityException) {
                update { linkFailed("Bluetooth access lost. Check Nearby devices permission.") }
            }
        }
        return Admission.Started
    }

    // The launcher and the live viewer share a single serial request slot.
    // A pending recording takes ownership only after its previous prompt arrives.
    private val reader = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var pollBusy = false
    private var preview: TunedSchedule? = null
    private var previewStats: AcquisitionStats? = null
    internal var lastPreview by mutableStateOf("")
        private set
    private var viewing = false
    private val heartbeat = Runnable { pollOnce() }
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

    internal val window = LiveWindow()
    var sessionBytes by mutableLongStateOf(0L)
        private set

    @Volatile private var dashboardMetrics = emptySet<String>()

    internal fun dashboardPreview(commands: Set<String>) {
        if (commands == dashboardMetrics) return
        dashboardMetrics = commands
    }

    fun viewLive(enabled: Boolean) {
        if (!enabled) dashboardMetrics = emptySet()
        if (!enabled) runningSamples = 0
        viewing = enabled
        if (enabled && vehicleEnabled && autoStart && visible && !active && !liveSession && !needsAccess && bluetoothOn &&
            selected != null) connect()
        if (!recording && !pendingStart) resetPreview()
    }

    private fun resetPreview() {
        main.removeCallbacks(heartbeat)
        preview = null
        previewStats?.let { lastPreview = it.report() }
        previewStats = null
        if (!ecuResponding || recording || scanning) return
        if (viewing) {
            previewStats = AcquisitionStats(criticalPids.filter { it.drop(2).toInt(16) in targets })
            preview = TunedSchedule(targets.map { "01" + hex(it) } + "ATRV", tuning, polling) { dashboardMetrics }
            polling.snapshots.values.filter { it.command !in window.signals }.forEach(window::accept)
        }
        if (viewing || 12 in targets) main.post(heartbeat)
    }

    private var missingRpm = 0

    private fun updateEngine(tx: Transaction) {
        if (tx.command in measurements && tx.command != "ATRV") {
            val id = tx.command
            if (tx.samples.any { it.quality == "valid" }) {
                noData.remove(id)
                if (id in excluded) excluded = excluded - id
            } else if (tx.samples.any { it.quality == "NO DATA" }) {
                noData[id] = (noData[id] ?: 0)+1
                if (noData[id] == 3) excluded = excluded + id
            } else noData.remove(id)
        }
        if (tx.command != "010C") return
        engineRunning = tx.samples.firstOrNull { it.quality == "valid" }
            ?.value?.toDoubleOrNull()?.let { it > 0 }
        if (engineRunning == null) missingRpm++ else missingRpm = 0
        ecuResponding = missingRpm < 3
        if (!ecuResponding && recording && !liveSession && !stopping) stopRecording()
        if (!recording && !pendingStart && visible && vehicleEnabled && autoStart && autoArmed && viewing) {
            val rpm = tx.samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull()
            runningSamples = if (rpm != null && rpm >= 450) runningSamples + 1 else 0
            if (runningSamples >= 2 && !managingFiles) startRecording()
        }
    }

    private fun pollOnce() {
        val link = connection ?: return
        if (scanning || recording || pollBusy || !ecuResponding) return
        val plan = preview
        val start = SystemClock.elapsedRealtime()
        val command = if (plan == null) {
            if (12 !in targets) return
            "010C"
        } else plan.next(start) ?: run { main.postDelayed(heartbeat, 250); return }
        val lease = link.acquire(ScannerOwner.PREVIEW) ?: return
        pollBusy = true
        val session = tuning
        val fast = plan != null && session != null
        val previewAccess = Acquisition(lease, emptyList(), session, polling)
        reader.execute {
            val tx = try {
                previewAccess.configure(fast)
                val reply = lease.exchange(command, 5_000)
                Transaction(command, reply.sentMs, reply.receivedMs, "${reply.raw}>",
                    if (fast && command.startsWith("01")) decodeCan(command, reply.raw, session!!.pair.ecu, true)
                    else readings(command, reply.raw))
            } catch (_: IOException) {
                null
            } finally {
                lease.release()
            }
            main.post {
                if (connection !== link) return@post
                pollBusy = false
                if (tx == null) {
                    if (fast) session?.failed(command)
                    disconnect("Scanner timed out. Reconnect to try again.")
                    return@post
                }
                val parts = if (!tx.received && members(command).size>1) emptyList() else tx.logical()
                if (plan!=null && plan===preview) previewStats?.add(tx)
                plan?.accept(tx)
                for (part in parts) updateEngine(part)
                if (recording) return@post
                if (plan != null && preview === plan) parts.forEach(window::preview)
                if (pendingStart) {
                    if (dispatcher.previewFinished() is Admission.Denied) resetPreview()
                } else if (ecuResponding) {
                    main.postDelayed(heartbeat, if (viewing) 15L else 3000L)
                }
            }
        }
    }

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
        previewBusy = pollBusy,
        storageAvailable = context.filesDir.usableSpace >= RecordingWriter.MIN_FREE_BYTES,
        locationGranted = locationGranted
    )

    private fun reportDenial(reason: Refusal) {
        if (!recording && !pendingStart && !scanning) status = reason.message
        if (reason == Refusal.STORAGE || reason == Refusal.SERVICE) lastSession = reason.message
        if (visible) android.widget.Toast.makeText(context, reason.message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun startOperation(request: OperationRequest): Admission = when (request) {
        OperationRequest.Rediscover -> scan().also {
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
            diagnostics.options(op, available, advertisedPids.toSet(), scanner, tuning, useEon)
        } else {
            CaptureOptions(op, gpsEnabled && locationGranted, accelerometer, gyroscope, motionHz,
                compressLogs && (accelerometer || gyroscope), saveRaw, reconnectEnabled, autoEnd, graceMinutes,
                available, advertisedPids.toSet(), scanner, tuning.takeUnless { phoneOnly }, polling, null,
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
            resetPreview()
            return Admission.Denied(Refusal.SERVICE)
        }
        main.removeCallbacks(heartbeat)
        preview = null
        autoArmed = false
        runningSamples = 0
        lastScreen = op.screen
        lastTitle = op.title
        startedAt = current.clock.startMs
        userMarkerCount = 0
        markers = emptyList()
        requestCount = 0
        sessionBytes = 0
        phoneStatus = ""
        quality = ""
        live = emptyMap()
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
                    updateEngine(tx)
                    live = live + (tx.command to tx)
                    if (tx.received) validCounts = validCounts + (tx.command to (validCounts.getOrDefault(tx.command, 0) + 1))
                }
            } },
            sensors = { message -> update { phoneStatus = message } },
            progress = { progress -> update { diagnostics.updateProgress(progress) } },
            gap = { update { dropTransport(); window.clear(); live = emptyMap() } },
            storageError = { update { storageError = true } }
        )
        val initial = lease?.let { Acquisition(it, config.commands, config.initialSession, config.initialMemory) }
        val execution = CaptureExecution(current, feedback, fuel, Observations(config.initialSession?.pair?.ecu,
            if (config.operation == CaptureOperation.Trip) evidence else emptyMap()),
            store, ::recover) { dashboardMetrics }
        thread(name = "ELM-capture") {
            try {
                execution.execute(initial)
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
        val key = config.initialSession?.pair?.key
        if (op == CaptureOperation.Trip && run.batch.changed.isNotEmpty() && !current.partial &&
            (tuning === config.initialSession || tuning?.pair === config.initialSession?.pair ||
                key != null && tuning?.pair?.key == key)) {
            evidence = run.batch.snapshot()
            excluded = evidence.filterValues { it.unsupported }.keys
            for (id in run.batch.changed) if (evidence[id]?.outcome == "validated") {
                polling.retired.remove(id)
                polling.failures.remove(id)
                polling.retry.remove(id)
            }
        }
        // Only publish verified optimization after the lease and files closed successfully.
        val target = tuning
        if (op is CaptureOperation.Optimize && !current.partial && !current.stop.get() &&
            current.name in sessions && target != null && target.pair == config.initialSession?.pair) {
            config.initialSession.tune?.takeIf { it != target.tune }?.let { plan ->
                target.memory.verified(plan)
                target.save(plan)
            }
        }
        if (op.diagnostic) diagnostics.finished(run, sessions, connection != null)?.let { status = it }
        if (current.autoStopped || !visible || current.partial || !ecuResponding) {
            disconnect()
            status = current.endReason
        } else resetPreview()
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
        main.removeCallbacks(heartbeat)
        tuning=null
        failure = message.takeUnless { it == "Disconnected" }
        ecuResponding = false
        engineRunning = null
        missingRpm = 0
        protocol = ""
        pollBusy = false
        dispatcher.cancelPending()
        preview = null
        window.clear()
        connection = null
        targets = emptyList()
        scanning = false
        active = false
        status = message
        old.close()
    }
}

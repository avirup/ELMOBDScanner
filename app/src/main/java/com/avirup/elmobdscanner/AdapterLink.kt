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
    private val dispatcher = OperationDispatcher()
    private val session get() = dispatcher.active
    val recording get() = session != null
    val stopping get() = session?.stopping == true
    val pendingStart get() = dispatcher.pending != null || rediscoveryPending
    internal val diagnosticActive get() = (session?.options?.operation ?: dispatcher.pending)?.diagnostic == true
    internal val diagnosticWindow = LiveWindow()
    internal val control: RecordingControl? get() = session?.takeIf { it.options.operation.background }
    internal var live by mutableStateOf(emptyMap<String, Transaction>())
        private set
    private val recordings = RecordingRepository(context.applicationContext)
    val sessions get() = recordings.sessions
    val exportStatus get() = recordings.exportStatus
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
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
    internal var cycle by mutableStateOf<DiagnosticCycle?>(null)
        private set
    internal val sessionStore = recordings.sessionStore
    private val store = CapabilityStore(context.applicationContext)
    private var storageError by mutableStateOf(false)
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
        appendLine("Request history")
        appendLine("Last result · successful checks / total · mean and maximum latency")
        for ((cmd,e) in evidence.toSortedMap()) {
            val state = if (cmd in excluded) "unavailable" else e.outcome
            appendLine("$cmd · $state · ${e.successes}/${e.checks} · ${e.elapsed/e.checks} ms mean · ${e.worstMs} ms max")
            appendLine(java.util.Date(e.checked).toString())
        }
    }
    private var advertisedPids = emptySet<Int>()
    private fun saveCycle(value: DiagnosticCycle?) {
        cycle = value
        tuning?.pair?.key?.let { key ->
            history.edit().putString("cycle-$key", value?.encode()).apply()
        }
    }
    internal fun resetCycle() {
        if (!recording && !pendingStart) saveCycle(null)
    }

    internal fun forgetTuning() {
        if (!recording && !pendingStart && !pollBusy && !scanning) {
            tuning?.save(null)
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

    fun scan() {
        val link = connection ?: return
        if (reply.isBlank() || scanning || (recording && recovery == null) || pollBusy) return
        val lease = link.acquire(ScannerOwner.DISCOVERY) ?: return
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
                    evidence = prior
                    noData.clear()
                    excluded = prior.filterValues { it.unsupported }.keys
                    tuning=session
                    advertisedPids = advertised.toSet()
                    cycle = session?.pair?.key?.let { key ->
                        DiagnosticCycle.restore(history.getString("cycle-$key", null), sessions)
                    }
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
    private var rediscoveryPending by mutableStateOf(false)
    var taskScreen by mutableStateOf("Live data")
        private set
    var taskTitle by mutableStateOf("")
        private set
    var requestCount by mutableStateOf(0)
        private set
    val markedTest get() = session?.options?.marked == true
    internal var markers by mutableStateOf(emptyList<Marker>())
        private set
    var latestSnapshot by mutableStateOf(history.getString("standardScan", "").orEmpty())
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
                if (!ecuResponding) {
                    dispatcher.takePending()
                    rediscoveryPending = false
                } else if (rediscoveryPending) {
                    rediscoveryPending = false
                    scan()
                } else if (pendingStart) {
                    dispatcher.takePending()?.let(::submit)
                    if (!recording) resetPreview()
                } else {
                    main.postDelayed(heartbeat, if (viewing) 15L else 3000L)
                }
            }
        }
    }

    val benchmarking get() = session?.options?.timed == true
    var lastBenchmark by mutableStateOf(history.getString("benchmark", "").orEmpty())
        private set

    var vehicleEnabled by mutableStateOf(history.getBoolean("vehicleEnabled",true))
    var reconnectEnabled by mutableStateOf(history.getBoolean("reconnectEnabled",true))
    internal val phoneOnlySession get() = session?.phoneOnly == true
    val hasPhoneInput get() = gpsEnabled || accelerometer || gyroscope
    var gpsEnabled by mutableStateOf(history.getBoolean("gps", true) &&
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    var compareEon by mutableStateOf(BuildConfig.DIAGNOSTICS && history.getBoolean("researchComparison",false))
        private set

    internal var fullHyundai by mutableStateOf(BuildConfig.DIAGNOSTICS && history.getBoolean("fullHyundai",false))
        private set
    internal var captureProgress by mutableStateOf<CaptureProgress?>(null)
        private set
    internal fun setFullCapture(enabled: Boolean) {
        if (recording || pendingStart || !BuildConfig.DIAGNOSTICS) return
        fullHyundai=enabled
        history.edit().putBoolean("fullHyundai",enabled).apply()
    }

    internal var researchPlan by mutableStateOf(ResearchPlan(activeBlocks, emptyList()))
    internal fun startResearch() = submit(CaptureOperation.Research(researchPlan))

    fun toggleComparison(value: Boolean) {
        compareEon = value
        history.edit().putBoolean("researchComparison",value).apply()
    }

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
    val diagnosing get() = diagnosticActive && !benchmarking
    var lastDiagnostics by mutableStateOf(history.getString("diagnostics", "").orEmpty())
        private set

    internal fun startHyundai(test: Experiment, condition: String) = submit(CaptureOperation.Manufacturer(test, condition))
    fun startMarked(condition: String) = submit(CaptureOperation.Marked(condition))
    fun startSnapshot(before: Boolean, candidates: Boolean = false, standalone: Boolean = false) =
        submit(CaptureOperation.Snapshot(when {
            standalone -> CaptureOperation.Scan.QUICK
            before -> CaptureOperation.Scan.BEFORE
            else -> CaptureOperation.Scan.AFTER
        }, candidates))
    internal fun startDiagnosticDrive(guided: Boolean) {
        val mode = when {
            fullHyundai -> CaptureOperation.DriveMode.FULL
            compareEon && eon -> CaptureOperation.DriveMode.COMPARISON
            else -> CaptureOperation.DriveMode.STANDARD
        }
        if (guided) submit(CaptureOperation.Guided(mode))
        else when (mode) {
            CaptureOperation.DriveMode.FULL -> submit(CaptureOperation.Full)
            CaptureOperation.DriveMode.COMPARISON -> submit(CaptureOperation.Comparison)
            CaptureOperation.DriveMode.STANDARD -> return
        }
    }
    fun startRecording() = submit(if (vehicleEnabled) CaptureOperation.Trip else CaptureOperation.Phone)
    fun startBenchmark() = submit(CaptureOperation.Benchmark)
    internal fun startLab(tests: Set<LabTest>) = submit(CaptureOperation.Lab(PollingLab(tests.toSet())))
    internal fun verifySchedule() = submit(CaptureOperation.Verify)
    internal fun optimize(extended: Boolean) = submit(CaptureOperation.Optimize(extended))
    fun rediscover() {
        if (!BuildConfig.DIAGNOSTICS || recording || pendingStart || scanning || !ecuResponding || managingFiles) return
        taskScreen = "Diagnostics"
        taskTitle = "Discovery"
        if (pollBusy) rediscoveryPending = true else scan()
    }

    private fun submit(op: CaptureOperation) {
        if (rediscoveryPending) return
        dispatcher.request(op, this, pollBusy, ::beginCapture)
        if (dispatcher.pending === op) {
            taskScreen = op.screen
            taskTitle = op.title
        }
    }

    private fun beginCapture(op: CaptureOperation) {
        val phoneOnly = op == CaptureOperation.Phone
        if (phoneOnly && connection != null) disconnect()
        val background = op.background
        if (context.filesDir.usableSpace < RecordingWriter.MIN_FREE_BYTES) {
            status = "Low storage · free up space before recording"
            lastSession = status
            return
        }
        val useEon = !phoneOnly && eon
        val guidedMode = (op as? CaptureOperation.Guided)?.mode
        val full = op == CaptureOperation.Full || guidedMode == CaptureOperation.DriveMode.FULL
        val compare = full || op is CaptureOperation.Marked || op == CaptureOperation.Comparison ||
            guidedMode == CaptureOperation.DriveMode.COMPARISON
        val selectedPlan = if (full) ResearchPlan(activeBlocks, emptyList()) else
            (op as? CaptureOperation.Research)?.plan ?: researchPlan
        val gps = background && gpsEnabled &&
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (phoneOnly && !gps && !accelerometer && !gyroscope) {
            status = "Enable a phone sensor or allow location access."
            return
        }
        val config = CaptureOptions(op, gps, background && accelerometer, background && gyroscope, motionHz,
            background && compressLogs && (accelerometer || gyroscope), op.diagnostic || saveRaw,
            reconnectEnabled, autoEnd, graceMinutes,
            targets.sortedBy { if (it == 12 || it == 13) 0 else 1 }.map { "01" + hex(it) } + "ATRV",
            advertisedPids.toSet(), selected?.label.orEmpty() + " · " + protocol, tuning.takeUnless { phoneOnly },
            polling, cycle, selectedPlan.copy(blocks = selectedPlan.blocks.toList(), references = selectedPlan.references.toList()),
            useEon, compare)
        val fuel = if (config.marked || background && useEon) FuelEngine(context.fuelConfig()) else null
        val current = RecordingSession(context, config, recordings, ::cancelCapture, ::radioOff) {
            captureProgress?.headline(SystemClock.elapsedRealtime()) ?: status
        }
        val lease = if (phoneOnly) null else connection?.acquire(
            if (op.diagnostic) ScannerOwner.DIAGNOSTICS else ScannerOwner.RECORDING
        ) ?: return
        dispatcher.begin(current)
        try {
            current.startService()
        } catch (_: RuntimeException) {
            dispatcher.complete(current)
            lease?.release()
            lastSession = "Recording could not start. Check app permissions."
            status = lastSession
            resetPreview()
            return
        }
        main.removeCallbacks(heartbeat)
        preview = null
        autoArmed = false
        runningSamples = 0
        taskScreen = op.screen
        taskTitle = op.title
        startedAt = current.clock.startMs
        userMarkerCount = 0
        markers = emptyList()
        requestCount = 0
        captureProgress = if (full) CaptureProgress() else null
        sessionBytes = 0
        phoneStatus = ""
        quality = ""
        live = emptyMap()
        validCounts = emptyMap()
        if (op.diagnostic) {
            diagnosticWindow.clear()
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
                if (op.diagnostic) diagnosticWindow.accept(tx) else {
                    window.accept(tx)
                    derived.forEach(window::accept)
                    updateEngine(tx)
                    live = live + (tx.command to tx)
                    if (tx.received) validCounts = validCounts + (tx.command to (validCounts.getOrDefault(tx.command, 0) + 1))
                }
            } },
            sensors = { message -> update { phoneStatus = message } },
            progress = { progress -> update { captureProgress = progress } },
            gap = { update { dropTransport(); window.clear(); live = emptyMap() } },
            storageError = { update { storageError = true } }
        )
        val initial = lease?.let {
            val local = if (op.diagnostic && background) tuning?.let { t -> TuneSession(t.pair, null) {} } else tuning
            Acquisition(it, config.commands, local, if (op.diagnostic) PollMemory() else polling)
        }
        val execution = CaptureExecution(current, feedback, fuel, Observations(config.initialSession?.pair?.ecu, evidence),
            store, ::recover) { dashboardMetrics }
        thread(name = "ELM-capture") {
            try {
                execution.execute(initial)
            } finally {
                update { completeCapture(execution) }
            }
        }
    }

    private fun completeCapture(run: CaptureExecution) {
        val current = run.session
        val config = current.options
        val op = config.operation
        val name = current.name
        val cycleAtStart = config.initialCycle
        recordings.publishFiles(run.files)
        current.stopService()
        dispatcher.complete(current)
        recovery = null
        captureProgress = null
        if (!op.diagnostic) window.endTrip()
        if (op.background) lastSession = current.endReason
        status = current.endReason
        val key = config.initialSession?.pair?.key
        if (run.batch.changed.isNotEmpty() && (!current.partial || config.timed) &&
            (tuning === config.initialSession || key != null && tuning?.pair?.key == key)) {
            evidence = run.batch.snapshot()
            excluded = evidence.filterValues { it.unsupported }.keys
            for (id in run.batch.changed) if (evidence[id]?.outcome == "validated") {
                polling.retired.remove(id)
                polling.failures.remove(id)
                polling.retry.remove(id)
            }
        }
        if (!current.partial && name in sessions) {
            if (run.driveComplete && cycleAtStart != null && connection != null) saveCycle(cycleAtStart.copy(drive = name))
            if (config.scan != null) {
                if (run.scanComplete) when (config.scan) {
                    CaptureOperation.Scan.BEFORE -> saveCycle(DiagnosticCycle(name, additional = run.additional))
                    CaptureOperation.Scan.AFTER -> if (cycleAtStart != null && cycleAtStart.drive.isNotEmpty() &&
                        !cycleAtStart.complete) saveCycle(cycleAtStart.copy(after = name))
                    else -> Unit
                }
                latestSnapshot = run.result
                history.edit().putString("standardScan", run.result).apply()
            }
            if (!op.background) {
                if (config.timed) {
                    lastBenchmark = "$name\n\n${run.result}"
                    history.edit().putString("benchmark", lastBenchmark).apply()
                } else {
                    lastDiagnostics = run.result
                    history.edit().putString("diagnostics", lastDiagnostics).apply()
                }
                status = when {
                    config.scan != null -> if (run.scanComplete) "Snapshot saved" else "Incomplete scan · Check parked status"
                    config.timed -> run.result.lineSequence().firstOrNull().orEmpty()
                    else -> run.result.substringAfter('\n').substringBefore('\n')
                }
            }
        }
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
            if (cycle?.files?.any { it in removed } == true) saveCycle(null)
            if (!motionOnly) clearDiagnosticReferences(completed)
            done(completed)
        }
    }

    private fun clearDiagnosticReferences(deleted: Set<String>) {
        if (deleted.isEmpty()) return
        val edit = history.edit()
        if (latestSnapshot.lineSequence().first() in deleted) {
            latestSnapshot = ""
            edit.remove("standardScan")
        }
        if (lastDiagnostics.lineSequence().first() in deleted) {
            lastDiagnostics = ""
            edit.remove("diagnostics")
        }
        if (lastBenchmark.lineSequence().first() in deleted) {
            lastBenchmark = ""
            edit.remove("benchmark")
        }
        for (test in Experiment.entries) {
            val key = "previous-${test.name}"
            if (history.getString("$key-file", null) in deleted) edit.remove(key).remove("$key-file")
        }
        edit.apply()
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
        dispatcher.takePending()
        rediscoveryPending = false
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

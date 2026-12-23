package com.avirup.elmobdscanner

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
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
import android.content.Intent
import java.io.File
import android.net.Uri
import java.util.concurrent.atomic.AtomicBoolean
import android.os.SystemClock
import java.util.concurrent.TimeUnit
import java.util.UUID
import kotlin.concurrent.thread

data class PairedAdapter(val label: String, val device: BluetoothDevice)

// The main thread owns the session. Closing the socket cancels blocking RFCOMM I/O.
class AdapterLink(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var deadline: Runnable? = null
    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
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
    var recording by mutableStateOf(false)
        private set
    var stopping by mutableStateOf(false)
        private set
    internal var live by mutableStateOf(emptyMap<String, Transaction>())
        private set
    private var stopRequested = AtomicBoolean()
    private val reports = File(context.filesDir, "diagnostic-reports")
    private val logs = File(context.filesDir, "sessions")
    var sessions by mutableStateOf(logs.list()?.sortedDescending().orEmpty())
        private set
    var exportStatus by mutableStateOf("")
        private set
    private var prompts = PromptSlot()
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    var validCounts by mutableStateOf(emptyMap<String, Int>())
        private set
    var startedAt by mutableLongStateOf(0L)
        private set
    var scanExportStatus by mutableStateOf("")
        private set
    var saved by mutableStateOf(history.getString("last", "").orEmpty()
        .replace("Protocol: AUTO, (A6)", "Protocol: $CAN_6 (A6)"))
        private set

    internal var visible = false
    internal var liveSession by mutableStateOf(false)
        private set
    internal var reconnecting by mutableStateOf(false)
        private set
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
    @Volatile private var serviceError = false
    internal var serviceToken = ""
        private set
    private val serviceIntent = Intent(context, RecordingService::class.java)
    internal var tuning by mutableStateOf<TuneSession?>(null)
        private set
    internal var cycle by mutableStateOf<DiagnosticCycle?>(null)
        private set
    internal val sessionStore = SessionStore(context.applicationContext)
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
    private data class Transport(val link: BluetoothSocket, val queue: PromptSlot,
                                 val commands: List<String>, val session: TuneSession?,
                                 val memory: PollMemory = session?.memory ?: PollMemory()) {
        fun configure(enabled: Boolean) {
            session?.configure(enabled) { command ->
                queue.exchange(4) {
                    link.outputStream.write("$command\r".toByteArray(Charsets.US_ASCII))
                }.raw
            }
        }
    }
    private var recovery: CompletableFuture<Transport?>? = null
    var managingFiles by mutableStateOf(false)
        private set

    private val recoveryIndex = CompletableFuture.runAsync { sessionStore.recover() }

    init {
        history.getString("openLog", null)?.let { name ->
            managingFiles = true
            lastSession = "Checking interrupted recording…"
            val present = name in sessions
            // Hide the interrupted session until all its files have been checked.
            sessions = sessions.filterNot { it == name }
            thread(name = "Trip-recovery") {
                val repaired = runCatching { recoverRecording(logs,reports,name) }
                val result = when {
                    repaired.isFailure -> "Partial recording · recovery failed"
                    !present -> "Interrupted before the first log was saved"
                    repaired.getOrThrow() > 0 -> "Interrupted · incomplete CSV tail removed"
                    else -> "Interrupted · partial log recovered"
                }
                val edit = history.edit().remove("openLog").putString("sessionResult",result)
                if (present) edit.putString("result:$name",result)
                edit.commit()
                val files = logs.list()?.sortedDescending().orEmpty()
                main.post {
                    lastSession = result
                    sessions = files
                    managingFiles = false
                }
            }
        }
    }

    internal fun serviceFailed() {
        if (!liveSession) return
        serviceError = true
        stopRecording()
    }

    internal fun radioOff() {
        if (!liveSession || phoneOnlySession || socket == null) return
        linkFailed("Bluetooth switched off")
    }

    private fun dropTransport() {
        tuning = null
        cancelTimeout()
        val old = socket
        socket = null
        scanning = false
        active = false
        engineRunning = null
        ecuResponding = false
        targets = emptyList()
        main.removeCallbacks(heartbeat)
        prompts.close()
        runCatching { old?.close() }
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
    // socket until fresh discovery succeeds. No second polling loop is started.
    private fun recover(stop: AtomicBoolean): Transport? {
        val until = SystemClock.elapsedRealtime() + 60_000L
        for (delay in listOf(1000L, 3000L, 6000L, 10000L)) {
            val attempt = CompletableFuture<Transport?>()
            main.post {
                if (stopRequested !== stop || stop.get()) return@post
                reconnecting = true
                dropTransport()
                window.clear()
                live = emptyMap()
                recovery = attempt
                status = "Scanner interrupted · retrying"
                main.postDelayed({
                    if (recovery !== attempt || stop.get() || SystemClock.elapsedRealtime() >= until) return@postDelayed
                    connect()
                    if (socket == null) attempt.complete(null)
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

    fun exportScan(destination: Uri) {
        val contents = saved
        scanExportStatus = "Saving discovery report…"
        thread(name = "Scan-export") {
            val result = runCatching {
                val output = context.contentResolver.openOutputStream(destination) ?: throw IOException()
                output.bufferedWriter().use { it.write(contents) }
            }
            main.post { scanExportStatus = if (result.isSuccess) "Report exported" else "Report export failed" }
        }
    }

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
        if (active || liveSession) return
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
        if (liveSession && recovery == null) return
        if (!liveSession) { autoArmed = true; runningSamples = 0 }
        val device = selected?.device ?: return
        if (active) return
        failure = null
        reply = ""
        val link = try {
            device.createRfcommSocketToServiceRecord(spp)
        } catch (_: SecurityException) {
            refresh()
            return
        } catch (_: IOException) {
            status = "Cannot open Bluetooth Classic. Check pairing and refresh."
            failure = status
            return
        }
        socket = link
        targets = emptyList()
        live = emptyMap()
        report = ""
        transcript = ""
        val responses = PromptSlot()
        prompts = responses
        active = true
        status = "Connecting via Bluetooth Classic…"
        timeout(15_000, "Connection timed out. Check power and close other scanner apps.")
        thread(name = "ELM-SPP") {
            var failure = "SPP connection failed. Check pairing and close other scanner apps."
            try {
                link.connect()
                main.post {
                    if (socket === link) {
                        status = "Connected · Waiting for ATI…"
                        timeout(5_000, "Connected but no ATI prompt. Reconnect to retry.")
                    }
                }
                failure = "Bluetooth opened but ATI failed. Check the adapter."
                val input = link.inputStream.buffered()
                link.outputStream.apply {
                    write("ATI\r".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val response = StringBuilder()
                while (true) {
                    val byte = input.read()
                    if (byte < 0 || response.length >= 1024) throw IOException()
                    if (byte == '>'.code) break
                    response.append(byte.toChar())
                }
                val lines = response.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val identity = lines.filterNot { it.equals("ATI", ignoreCase = true) }
                main.post {
                    if (socket === link) {
                        cancelTimeout()
                        reply = lines.joinToString("\n") + "\n>"
                        status = if (identity.isEmpty() || identity.any {
                            it.uppercase() in setOf("?", "ERROR", "NO DATA", "STOPPED", "OK")
                        }) "Connected · Identity unavailable" else "Connected · ATI received"
                        scan()
                    }
                }
                failure = "Bluetooth connection lost."
                // Keep a single reader so disconnects are observed even between scans.
                response.clear()
                while (true) {
                    val byte = input.read()
                    if (byte < 0 || response.length >= 8192) throw IOException()
                    if (byte == '>'.code) {
                        responses.receive(response.toString(), SystemClock.elapsedRealtime())
                        response.clear()
                    } else response.append(byte.toChar())
                }
            } catch (_: IOException) {
                // Use the current operation's message below.
            } catch (_: SecurityException) {
                failure = "Bluetooth access lost. Check Nearby devices permission."
            } finally {
                main.post { if (socket === link) linkFailed(failure) }
            }
        }
    }

    fun scan() {
        val link = socket ?: return
        if (reply.isBlank() || scanning || (recording && recovery == null) || pollBusy) return
        main.removeCallbacks(heartbeat)
        ecuResponding = false
        engineRunning = null
        missingRpm = 0
        protocol = ""
        targets = emptyList()
        scanExportStatus = ""
        live = emptyMap()
        val responses = prompts
        tuning = null
        val address = selected?.device?.address.orEmpty()
        scanning = true
        report = ""
        transcript = ""
        thread(name = "ELM-discovery") {
            val log = StringBuilder()
            fun update(action: () -> Unit) {
                main.post { if (socket === link) action() }
            }
            try {
                val advertised = linkedSetOf<Int>()
                val maps = linkedMapOf<String,String>()
                var firmware = ""
                var bus = ""
                fun exchange(command: String, privateId: Boolean = false): String {
                    val seconds = if (command == "0100") 35L else 10L
                    update {
                        status = "Reading $command…"
                        timeout(seconds * 1000 + 1000, "$command timed out. Reconnect to retry.")
                    }
                    val start = SystemClock.elapsedRealtime()
                    val raw = responses.exchange(seconds) {
                        link.outputStream.write("$command\r".toByteArray(Charsets.US_ASCII))
                    }.raw
                    val elapsed = SystemClock.elapsedRealtime() - start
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
                update { cancelTimeout() }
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
                    cancelTimeout()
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
                        scanExportStatus = ""
                    } else status = "No support map · Previous saved report retained"
                    recovery?.let { attempt ->
                        if (targets.isEmpty()) attempt.complete(null)
                        else attempt.complete(Transport(link, responses, targets.map { "01" + hex(it) } + "ATRV",session,memory))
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
    private var deferred: (() -> Unit)? = null
    var taskScreen by mutableStateOf("Live data")
        private set
    var taskTitle by mutableStateOf("")
        private set
    var requestCount by mutableStateOf(0)
        private set
    var markedTest by mutableStateOf(false)
        private set
    private var markerLog: MarkerLog? = null
    internal var markers by mutableStateOf(emptyList<Marker>())
        private set
    var latestSnapshot by mutableStateOf(history.getString("standardScan", "").orEmpty())
        private set
    internal var userMarkerCount by mutableStateOf(0)
        private set

    internal fun mark(label: String) {
        if (!recording || (!markedTest && !liveSession) || stopping) return
        val marker = markerLog?.mark(if (liveSession) "User marker ${userMarkerCount + 1}" else label) ?: return
        userMarkerCount++
        markers = listOf(marker) + markers.take(9)
    }

    var pendingStart by mutableStateOf(false)
        private set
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
        val link = socket ?: return
        if (scanning || recording || pollBusy || !ecuResponding) return
        val plan = preview
        val start = SystemClock.elapsedRealtime()
        val command = if (plan == null) {
            if (12 !in targets) return
            "010C"
        } else plan.next(start) ?: run { main.postDelayed(heartbeat, 250); return }
        pollBusy = true
        val responses = prompts
        val session = tuning
        val fast = plan!=null && session!=null
        timeout(16000, "Scanner timed out. Reconnect to try again.")
        reader.execute {
            val raw = try {
                Transport(link,responses,emptyList(),session).configure(fast)
                responses.exchange(5) {
                    link.outputStream.write("$command\r".toByteArray(Charsets.US_ASCII))
                }.raw
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            val tx = raw?.let { Transaction(command, start, SystemClock.elapsedRealtime(),
                "$it>", if (fast && command.startsWith("01")) decodeCan(command,it,session!!.pair.ecu,true)
                    else readings(command, it)) }
            main.post {
                if (socket !== link) return@post
                pollBusy = false
                cancelTimeout()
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
                    pendingStart = false
                    deferred = null
                } else if (pendingStart) {
                    pendingStart = false
                    val action = deferred
                    deferred = null
                    action?.invoke()
                } else {
                    main.postDelayed(heartbeat, if (viewing) 15L else 3000L)
                }
            }
        }
    }


    var benchmarking by mutableStateOf(false)
        private set
    var lastBenchmark by mutableStateOf(history.getString("benchmark", "").orEmpty())
        private set

    var vehicleEnabled by mutableStateOf(history.getBoolean("vehicleEnabled",true))
    var reconnectEnabled by mutableStateOf(history.getBoolean("reconnectEnabled",true))
    internal var phoneOnlySession = false
        private set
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
        if (enabled) vehicleEnabled=true
        history.edit().putBoolean("fullHyundai",enabled).putBoolean("vehicleEnabled",vehicleEnabled).apply()
    }

    internal var researchPlan by mutableStateOf(ResearchPlan(activeBlocks, emptyList()))
    internal fun startResearch() = queue("Diagnostics","Research benchmark") {
        if (eon && 12 in targets && 13 in targets) record(true,research=researchPlan)
    }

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
    var diagnosing by mutableStateOf(false)
        private set
    var lastDiagnostics by mutableStateOf(history.getString("diagnostics", "").orEmpty())
        private set

    private fun queue(screen: String, title: String, action: () -> Unit) {
        if (screen == "Diagnostics" && !BuildConfig.DIAGNOSTICS) return
        if (!ecuResponding || scanning || pendingStart || recording || targets.isEmpty() || managingFiles) return
        taskScreen = screen
        taskTitle = title
        if (pollBusy) {
            deferred = action
            pendingStart = true
        } else action()
    }

    internal fun startHyundai(test: Experiment, condition: String) =
        queue("Diagnostics", test.title) { record(false, "hyundai-${test.name}", test, condition) }

    fun startMarked(condition: String) =
        queue("Diagnostics", "Parked recording") { record(false, "hyundai-Markers", condition = condition) }

    fun startSnapshot(before: Boolean, candidates: Boolean = false, standalone: Boolean = false) =
        queue("Diagnostics", if (standalone) "Fault scan" else if (before) "Before drive" else "After drive") {
            record(false, if (standalone) "faults" else if (before) "before" else "after", candidates = candidates)
        }

    internal fun startDiagnosticDrive() {
        if (BuildConfig.DIAGNOSTICS && cycle?.drive == "" && active && 13 in targets)
            queue("Live data", "Diagnostic drive") { record(false, guided = true) }
    }
    fun startRecording() {
        if (vehicleEnabled) return queue("Live data", "Live data") { record(false) }
        if (!hasPhoneInput || scanning || pendingStart || recording || managingFiles) return
        if (socket != null) disconnect()
        taskScreen = "Live data"
        taskTitle = "Phone recording"
        record(false,phoneOnly=true)
    }
    fun startBenchmark() = queue("Diagnostics", "Sampling benchmark") { record(true) }
    internal fun startLab(tests: Set<LabTest>) = queue("Diagnostics", "Polling tests") {
        record(true,lab = PollingLab(tests))
    }
    internal fun verifySchedule() = queue("Diagnostics","Verify polling") {
        if (tuning != null && 13 in targets) record(true,verify=true)
    }
    internal fun optimize(extended: Boolean) = queue("Diagnostics","Optimize polling") {
        if (BuildConfig.DIAGNOSTICS) tuning?.let { record(true,optimizer=Optimizer(it,extended)) }
    }
    fun rediscover() = queue("Diagnostics", "Discovery") { scan() }

    private fun record(timed: Boolean, phase: String? = null, test: Experiment? = null, condition: String = "", lab: PollingLab? = null, optimizer: Optimizer? = null,
                       candidates: Boolean = false, guided: Boolean = false, verify: Boolean = false, phoneOnly: Boolean = false, research: ResearchPlan? = null) {
        if (!BuildConfig.DIAGNOSTICS && (timed || phase!=null || guided)) return
        if ((phase == "before" || phase == "after" || phase == "faults") && 13 !in targets) return
        val link = socket
        if (!phoneOnly && (link == null || targets.isEmpty())) return
        if (recording || scanning || pollBusy) return
        phoneOnlySession = phoneOnly
        if (timed && 0x0C !in targets) return
        val marked = phase == "hyundai-Markers"
        markedTest = marked
        userMarkerCount = 0
        markers = emptyList()
        requestCount = 0
        benchmarking = timed
        diagnosing = phase != null
        val phone = !timed && phase == null
        if (phone) {
            if (!visible) return
            autoArmed = false
            runningSamples = 0
            quality = ""
            serviceError = false
            liveSession = true
            try {
                serviceToken = UUID.randomUUID().toString()
                context.startForegroundService(Intent(serviceIntent).putExtra("token",serviceToken))
            } catch (_: RuntimeException) {
                liveSession = false
                lastSession = "Recording could not start. Check app permissions."
                return
            }
        }
        val useEon = !phoneOnly && eon
        val full = phone && !phoneOnly && fullHyundai
        captureProgress = if (full) CaptureProgress() else null
        val selectedResearch = if (full) ResearchPlan(activeBlocks,emptyList()) else research ?: researchPlan
        val compare = full || marked || (phone && useEon && compareEon)
        val gps = phone && gpsEnabled
        val accel = phone && accelerometer
        val gyro = phone && gyroscope
        val compress = phone && compressLogs && (accel || gyro)
        val retainRaw = full || !phone || saveRaw
        main.removeCallbacks(heartbeat)
        preview = null
        if (phone) window.startTrip() else window.clear()
        sessionBytes = 0
        phoneStatus = ""
        val responses = prompts
        val stop = AtomicBoolean()
        stopRequested = stop
        val commands = targets.sortedBy { if (it == 12 || it == 13) 0 else 1 }
            .map { "01" + hex(it) } + "ATRV"
        live = emptyMap()
        recording = true
        stopping = false
        val clock = CaptureClock(SystemClock.elapsedRealtime(),java.time.Instant.now())
        startedAt = clock.startMs
        val fuel = if (marked || phone && useEon) FuelEngine(context.fuelConfig()) else null
        val events = if (marked || phone) MarkerLog(clock) else null
        val monitor = events?.let { log ->
            DriveMonitor { ms, label -> log.mark(label, ms) }
        }
        markerLog = events
        validCounts = emptyMap()
        status = when {
            timed -> "Starting benchmark…"
            phase != null -> "Reading diagnostics…"
            else -> "Recording trip"
        }
        exportStatus = ""
        val guard = TripGuard(autoEnd,
            graceMinutes * 60_000L, "010D" in commands)
        val initialSession = tuning.takeUnless { phoneOnly }
        val initialMemory = polling
        val cachedReadings = if (phoneOnly) emptyList() else initialMemory.snapshots.values.toList()
        if (phone) cachedReadings.filter { it.command !in window.signals }.forEach(window::accept)
        val batch = Observations(initialSession?.pair?.ecu,evidence)
        val stream = DerivedStream()
        val initialCycle = cycle
        val advertised = advertisedPids
        val scannerInfo = selected?.label.orEmpty() + " · " + protocol
        thread(name = "ELM-live") {
            lateinit var transport: Transport
            if (link != null) transport = Transport(link, responses, commands, initialSession,initialMemory)
            var endReason = "Recording saved"
            var sessionName = ""
            var autoStopped = false
            var gaps = 0
            var consecutiveGaps = 0
            var attempts = 0
            var validPids = 0
            var misses = 0
            var consecutiveMisses = 0
            var captureEnd: java.time.Instant? = null
            var closed = false
            var scanComplete = false
            var additional = if (guided) initialCycle?.additional.orEmpty() else emptyMap()
            var receivedDriveData = false
            fun update(action: () -> Unit) {
                main.post { if ((phone || socket === link) && stopRequested === stop) action() }
            }
            val capture = if (full) FullCapture { progress ->
                update { captureProgress=progress }
            } else null
            var eventFile: File? = null
            var recorder: PhoneRecorder? = null
            var bytes: java.io.BufferedWriter? = null
            var pairs: java.io.BufferedWriter? = null
            try {
                logs.mkdirs()
                val startUtc = clock.origin
                val stamp = startUtc.toString().replace(':', '-')
                // Keep the historical Driving suffix for trip import and sidecar compatibility.
                val prefix = (if (phoneOnly) "Phone-" else if (useEon) "Eon-" else "OBD-") + "$stamp-" + (phase ?: if (research!=null) "research" else if (verify) "verification" else if (optimizer!=null) "optimizer" else if (lab?.includeSurvey == true) "combined-tests" else if (lab != null) "polling-tests" else if (timed) "benchmark" else "Driving") +
                    if (condition.isEmpty()) "" else "_${condition.replace(' ', '_')}"
                val file = File(logs, "$prefix.csv")
                if (!file.createNewFile()) throw IOException("Recording name already in use")
                sessionName = file.name
                if (phone && !history.edit().putString("openLog", file.name).commit())
                    throw IOException("Cannot checkpoint recording")
                val knowledge = if (BuildConfig.DIAGNOSTICS && initialSession != null && (research != null || compare || test != null || lab != null || phase != null || guided))
                    runCatching { sessionStore.resolveKnowledge(initialSession.pair) }
                        .onFailure { update { storageError = true } }.getOrNull() else null
                val vehicle = initialSession?.pair?.vehicleId
                val approved = if (phone && compare && knowledge!=null && vehicle!=null) runCatching {
                    ApprovedSources(knowledge.fields.filter { it.reference!=null && sessionStore.review(vehicle,it).approved })
                }.onFailure { update { storageError=true } }.getOrNull() else null
                val stats = mutableMapOf<String,FieldStats>()
                val options = buildList {
                    knowledge?.let { add(it.tag) }
                    if (!phoneOnly) add(if (retainRaw) "Vehicle + raw" else "Vehicle")
                    if (gps) add("GPS")
                    if (accel) add("Accelerometer $motionHz Hz")
                    if (gyro) add("Gyroscope $motionHz Hz")
                    if (full) add("Full Hyundai · " + eonSweep.joinToString())
                    else if (compare || research!=null) add("Research " + selectedResearch.blocks.joinToString() + " · refs " + selectedResearch.references.joinToString().ifEmpty { "automatic" })
                    if (guided) add("Diagnostic drive")
                }.joinToString(" · ")
                runCatching {
                    recoveryIndex.join()
                    val packages = buildList {
                        if (!phoneOnly) add(Definitions.generic)
                        if (useEon || test != null) add(Definitions.eon)
                        knowledge?.let { add(it.catalogue) }
                    }
                    sessionStore.begin(sessionName,startUtc,initialSession?.pair,options,packages,fuel?.config)
                }.onFailure { update { storageError = true } }
                val eventCsv = File(reports, "$prefix-events.csv")
                eventFile = eventCsv
                if (accel || gyro || gps) {
                    recorder = PhoneRecorder(context, logs, prefix, clock) { message ->
                        update { phoneStatus = message }
                    }
                    recorder.start(gps, accel, gyro, motionHz)
                    if (phoneOnly && !recorder.available) {
                        endReason = "No selected phone sensor available"
                        stop.set(true)
                    }
                }
                val performance = if (phone && !phoneOnly) AcquisitionStats(criticalPids.filter { it in commands }) else null
                val referenceTimes = mutableMapOf<String,Long>()
                val liveDecoder = if (compare || research!=null) ExperimentalRun(Experiment.Engine, emptyMap()) else null
                val counts = if (research!=null || compare || test != null) CommandSummary() else null
                val comparison = if (research!=null || (compare && retainRaw) || test in setOf(Experiment.All,Experiment.Compare,Experiment.Engine,Experiment.Legacy,Experiment.Cluster)) {
                    reports.mkdirs()
                    bytes = File(reports, "$prefix-blocks.csv").bufferedWriter()
                    pairs = File(reports, "$prefix-pairs.csv").bufferedWriter()
                    ComparisonLog(bytes, pairs)
                } else null
                val baseline = "previous-${test?.name}"
                val run = test?.let {
                    val old = history.getStringSet(baseline, emptySet()).orEmpty()
                    ExperimentalRun(it, old.associate { entry -> entry.substringBefore('=') to entry.substringAfter('=') })
                }
                val share = if (test == Experiment.All) java.io.StringWriter().apply {
                    write(Transaction.HEADER)
                } else null
                var result = ""
                var sizeCheckedAt = 0L
                val parts = listOf(file, eventCsv) + listOf("gps","accel","gyro").map { File(logs, "$prefix-$it.csv") } +
                    listOf("blocks","pairs").map { File(reports, "$prefix-$it.csv") }
                SessionCsv(file.bufferedWriter()).use { writer ->
                    writer.write(Transaction.HEADER)
                    if (phoneOnly) Transaction("SESSION", startedAt, startedAt, "", listOf(
                        Reading("Sensors","Phone",options,"","configuration")
                    ), startUtc).appendTo(writer,"start")
                    if (phone) cachedReadings.forEach { cached ->
                        // This is a start-of-trip metadata row, not a new ECU sample.
                        cached.copy(startMs=startedAt,endMs=startedAt,utc=startUtc,
                            raw="",samples=cached.samples.map {
                            it.copy(quality="cached")
                        }).appendTo(writer,"connection-snapshot")
                    }
                    if (fuel != null) Transaction("FUEL",startedAt,startedAt,"",listOf(
                        Reading("Model settings", "Fuel", fuel.config.encode(), "", "configuration"),
                        Reading("Calibration", "Fuel", fuel.config.status, "", "configuration"),
                        Reading("VE percent", "Speed-density", number(fuel.config.ve), "%", "configuration"),
                        Reading("Flow per injector", "Injector", fuel.config.flow?.let(::number).orEmpty(), "cc/min", "configuration"),
                        Reading("Delay", "Injector", number(fuel.config.delay), "ms", "configuration"),
                        Reading("Pulse scale", "Injector", number(fuel.config.scale), "ms/count", "configuration"),
                        Reading("Correction", "Speed-density", number(fuel.config.airFactor), "x", "configuration"),
                        Reading("Correction", "Injector", number(fuel.config.injectionFactor), "x", "configuration")
                    ),startUtc).appendTo(writer,"fuel-v1")
                    writer.flush()
                    if (!phone) transport.configure(false)
                    fun request(wire: String, stage: String, deadlineMs: Long): Transaction {
                        val fast = phone && transport.session!=null
                        if (phone || verify) try {
                            transport.configure(fast && !compare || verify)
                        } catch (_: IOException) {
                            transport.session?.save(null)
                            if (verify) throw IOException("Adapter timing rejected. Reconnect.")
                            update { dropTransport() }
                            throw TransportLost()
                        }
                        val start = SystemClock.elapsedRealtime()
                        update {
                            if (phase != null && !stopping) status = "${run?.stage ?: taskTitle} · $wire"
                            timeout(12_000, "$wire stalled. Reconnect to retry.")
                        }
                        val response = try {
                            transport.queue.exchange(10) {
                                transport.link.outputStream.write("$wire\r".toByteArray(Charsets.US_ASCII))
                            }
                        } catch (_: IOException) {
                            null
                        }
                        val raw = response?.raw
                        val end = response?.receivedMs ?: SystemClock.elapsedRealtime()
                        val fields = if ((verify || research!=null) && raw!=null && wire.startsWith("01"))
                            decodeCan(wire,raw,initialSession!!.pair.ecu,true)
                        else if (raw!=null && optimizer!=null) labDecode(wire,raw,initialSession!!.pair.ecu)
                        else if (raw != null && stage == "diagnostic-live") {
                            if (labMessage(raw)?.first == additional[wire]) surveyReading(wire, raw)
                            else listOf(Reading(wire, "Unknown", "", "", "Missing or unexpected ECU reply"))
                        }
                        else if (raw!=null && fast && wire.startsWith("01")) decodeCan(wire,raw,transport.session!!.pair.ecu,true)
                        else if (raw != null && research!=null && wire !in driveBlocks) diagnosticReadings(wire,raw)
                        else if (raw != null && lab != null) lab.decode(wire,raw)
                        else if (raw != null && run != null) run.decode(wire, raw)
                        else if (raw != null && marked) liveDecoder!!.decode(wire, raw)
                        else if (raw != null && phase != null && (wire.startsWith("01") || wire == "ATRV"))
                            surveyReading(wire, raw)
                        else if (raw != null && liveDecoder != null && (stage == "setup" || wire in driveBlocks))
                            liveDecoder.decode(wire, raw)
                        else if (raw != null && phase != null) diagnosticReadings(wire, raw)
                        else if (raw != null) readings(wire, raw) else listOf(
                            Reading(if (run != null || lab != null || optimizer!=null) wire else names[wire.drop(2).toIntOrNull(16)] ?: "Adapter voltage",
                                "Unknown", "", "", if (stop.get()) "Interrupted" else "Timeout")
                        )
                        val original = Transaction(wire, start, end,
                            if (raw == null) "" else "$raw>", fields, clock.utc(end))
                        if (stage!="setup" && stage!="restore") performance?.add(original)
                        if (compare && stage=="live") {
                            for (id in members(wire)) if (original.received) referenceTimes[id]=end else referenceTimes.remove(id)
                        } else if (stage=="hyundai-live" && original.usableBlock()) {
                            selectedResearch.refs(wire,commands).mapNotNull(referenceTimes::get).maxOrNull()?.let { performance?.reference(end-it) }
                        }
                        if (BuildConfig.DIAGNOSTICS && optimizer==null && research==null && (stage != "setup" || wire.startsWith("ATSH"))) batch.observe(original)
                        // A malformed group belongs to the wire request only. It is
                        // not a missing RPM sample or a failure of every member.
                        if (fast && stage=="live" && members(wire).size > 1 && !original.received) {
                            stream.gap()
                            fuel?.gap()
                            (if (retainRaw) original else original.copy(raw="")).appendTo(writer,"group-failed")
                            attempts++
                            misses++
                            update { cancelTimeout(); requestCount++ }
                            if (raw == null) {
                                if (!compare && !stop.get()) transport.session?.failed(wire)
                                update { dropTransport() }
                                throw TransportLost()
                            }
                            return original
                        }
                        // Save all logical members of one prompt together before processing
                        // side effects such as guard decisions or comparison reports.
                        val decoded = if (fast || research!=null && original.received) original.logical().sortedBy { when(it.command) {
                            "015E" -> 3
                            "010C" -> 2
                            "010B" -> 1
                            else -> 0
                        } } else listOf(original)
                        for (part in decoded) {
                            val persisted = if (retainRaw) part else part.copy(raw = "")
                            val label = if (end > deadlineMs) "$stage-late" else if (wire!=part.command) "$stage-$wire" else stage
                            persisted.appendTo(writer,label,flush=false)
                        }
                        val extra = knowledge?.decode(original,retainRaw)
                        if (knowledge != null && extra != null)
                            extra.appendTo(writer,knowledge.tag,flush=false)
                        writer.flush()
                        extra?.samples?.forEach { sample ->
                            if (sample.signal != "Payload") stats.getOrPut(sample.signal) { FieldStats() }.accept(sample)
                        }
                        if (stage=="live" && approved!=null) decoded.forEach(approved::observe)
                        if (extra!=null && approved!=null && stage=="hyundai-live" && vehicle!=null) {
                            val fallback=approved.alternatives(extra) { field ->
                                update { window.withdraw(field) }
                                runCatching { sessionStore.decide(vehicle,field,Decision.Suspended) }
                                    .onFailure { update { storageError=true } }
                            }
                            if (fallback.isNotEmpty()) update { fallback.forEach { (tx,expiry) -> window.approved(tx,expiry) } }
                        }
                        for ((index,transaction) in decoded.withIndex()) {
                            val command=transaction.command
                            val samples=transaction.samples
                            val derived = if (phone && stage == "live") stream.process(transaction,true) else emptyList()
                            derived.forEach { it.appendTo(writer,"calculated-v1") }
                            val alternatives = if (phone && compare && useEon && stage == "hyundai-live")
                                Definitions.alternatives(transaction) else emptyList()
                            if (fuel != null && stage != "setup" && stage != "diagnostic-live") {
                                for (s in samples) {
                                    val model = fuel.accept(end,command,s.source,s.signal,s.value,s.quality,command=="010B" && decoded.any { it.command=="010C" }) ?: continue
                                    transaction.copy(command="FUEL", raw="", samples=fuel.result(model).readings(model))
                                        .appendTo(writer,"fuel-v1")
                                }
                            }
                            if (phone && stage == "live" && command.startsWith("01") && transaction.received)
                                validPids++
                            if (phone && index==0 && (stage == "live" || stage == "diagnostic-live") && command.startsWith("01")) {
                                attempts++
                                if (!transaction.received) misses++ else if (stage == "live") receivedDriveData = true
                                if (stage == "live") {
                                    consecutiveMisses = if (transaction.received) 0 else consecutiveMisses + 1
                                    if (transaction.received && "010C" !in transport.commands) consecutiveGaps = 0
                                }
                            }
                            if (monitor != null && stage != "setup" && stage != "diagnostic-live") {
                                for (sample in samples)
                                    monitor.accept(end, command, sample.source, sample.quality, sample.value)
                            }
                            events?.drain(eventCsv)
                            if ((phone || marked) && end - sizeCheckedAt >= 1000L) {
                                sizeCheckedAt = end
                                val size = parts.sumOf { it.length() }
                                if (phone && logs.usableSpace < 32L * 1024 * 1024) {
                                    endReason = "Stopped · low storage"
                                    stop.set(true)
                                }
                                val elapsed = (end - startedAt).coerceAtLeast(1L)
                                val summary = "%.1f PID/s · %d/%d missing · %d gaps".format(
                                    validPids * 1000.0 / elapsed, misses, attempts, gaps)
                                update { sessionBytes = size; if (phone) quality = summary }
                            }
                            comparison?.add(transaction,stage)
                            counts?.add(transaction,stage)
                            if (share != null && command !in privateCommands) transaction.appendTo(share, stage)
                            update {
                                cancelTimeout()
                                if (index==0) requestCount++
                                if (!phone && !marked) window.accept(transaction)
                                if ((phone || marked) && stage != "setup" && stage != "diagnostic-live") {
                                    window.accept(transaction)
                                    derived.forEach(window::accept)
                                    alternatives.forEach(window::alternative)
                                    updateEngine(transaction)
                                    live = live + (command to transaction)
                                    if (transaction.received) {
                                        validCounts = validCounts + (command to (validCounts.getOrDefault(command, 0) + 1))
                                    }
                                }
                            }
                            if (phone && raw == null) {
                                if (fast && !compare && !stop.get() && stage != "diagnostic-live") transport.session?.failed(wire)
                                update { dropTransport() }
                                throw TransportLost()
                            }
                            if (phone && command == "010D" && stage == "live")
                                guard.speed(end, samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull())
                            if (phone && command == "010C" && stage == "live") {
                                val rpm = samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull()
                                if (rpm != null) consecutiveGaps = 0
                                when (guard.rpm(end, rpm)) {
                                    TripGuard.Decision.RETRY -> throw TransportLost()
                                    TripGuard.Decision.WAIT -> {
                                        update { status = "Engine stopped · waiting up to $graceMinutes min" }
                                    }
                                    TripGuard.Decision.RESUMED -> {
                                        update { status = "Recording · engine restarted" }
                                    }
                                    TripGuard.Decision.FINISH -> {
                                        endReason = "Recording saved · engine off for $graceMinutes min"
                                        autoStopped = true
                                        events?.mark("Automatic stop")
                                        stop.set(true)
                                    }
                                    else -> Unit
                                }
                            }
                        }
                        if (phone && consecutiveMisses >= 8) throw TransportLost()
                        if (verify && raw == null && !stop.get()) initialSession?.failed(wire)
                        if (raw == null) throw IOException(if (stop.get()) "Link interrupted" else "$wire timed out")
                        return original
                    }
                    if (phoneOnly) {
                        update { status = "Recording phone sensors" }
                        events?.mark("Phone recording started")
                        while (!stop.get()) {
                            if (recorder?.available != true) {
                                endReason = "Recording stopped · phone sensors unavailable"
                                break
                            }
                            events?.drain(eventCsv)
                            val size = parts.sumOf { it.length() }
                            update { sessionBytes = size }
                            if (logs.usableSpace < 32L * 1024 * 1024) {
                                endReason = "Stopped · low storage"
                                break
                            }
                            Thread.sleep(500)
                        }
                        events?.mark("Phone recording stopped")
                        val end = SystemClock.elapsedRealtime()
                        Transaction("SESSION",end,end,"",listOf(
                            Reading("Outcome","Phone",endReason,"","status")
                        ),clock.utc(end)).appendTo(writer,"stop")
                    } else if (marked) {
                        result = file.name + "\n" + parkedCapture(stop::get) {
                            request(it, "parked", Long.MAX_VALUE)
                        }
                        events?.drain(eventCsv)
                    } else if (run != null) {
                        result = file.name + "\n" + run.capture(stop::get) { command ->
                            request(command, run.stage, Long.MAX_VALUE)
                        }
                        val prior = history.getString("$baseline-file", null)
                        if (prior != null) result += "\nComparison baseline · $prior"
                        reports.mkdirs()
                        File(reports, "$prefix.txt").writeText(result)
                        if (share != null) File(reports, file.name).writeText(share.toString())
                        if (run.finished && run.current.isNotEmpty()) {
                            val values = run.current.map { "${it.key}=${it.value}" }.toSet()
                            history.edit().putStringSet(baseline, values).putString("$baseline-file", file.name).apply()
                        }
                    } else if (phase != null) {
                        val scan = parkedReport(phase == "before", advertised, candidates, stop::get) {
                            request(it, phase, Long.MAX_VALUE)
                        }
                        scanComplete = scan.complete
                        additional = scan.additional
                        result = buildString {
                            appendLine(file.name)
                            appendLine(scannerInfo)
                            if (phase == "after" && scan.complete && initialCycle != null &&
                                initialCycle.drive.isNotEmpty() && !initialCycle.complete) {
                                appendLine("Baseline · " + initialCycle.before)
                                appendLine("Drive · " + initialCycle.drive)
                                appendLine(compareScans(readReport(initialCycle.before, false), scan.text))
                            }
                            append(scan.text)
                        }
                    } else if (research!=null) {
                        result = researchTrial(research,initialSession!!.pair,commands,stop::get,{ message ->
                            update { if (!stopping) status=message }
                        },{ text ->
                            reports.mkdirs()
                            File(reports,"$prefix.txt").writeText(text)
                        }) { cmd,stage -> request(cmd,stage,Long.MAX_VALUE) }
                    } else if (verify) {
                        update { status = "Checking polling for 30 seconds" }
                        result = verifyPolling(commands,initialSession!!,stop::get,SystemClock::elapsedRealtime) {
                            request(it,"verify",Long.MAX_VALUE)
                        }
                        // A missing prompt throws above. Never send a reset into a stalled stream.
                        transport.configure(false)
                    } else if (optimizer!=null) {
                        result=optimizer.run(commands,stop::get,{ message ->
                            update { if (!stopping) status=message }
                        },{ text ->
                            reports.mkdirs()
                            File(reports,"$prefix.txt").writeText(text)
                        }) { cmd,stage -> request(cmd,stage,Long.MAX_VALUE) }
                    } else if (lab != null) {
                        lab.saveBenchmark = { text ->
                            reports.mkdirs()
                            File(reports, "$prefix.txt").writeText(text)
                        }
                        result = lab.run(commands,stop::get,{ message ->
                            update { if (!stopping) status = message }
                        },SystemClock::elapsedRealtime,::request)
                    } else if (timed) {
                        result = if (!request("010D", "parked", Long.MAX_VALUE).stationary())
                            "Stopped · speed unavailable or vehicle moving"
                        else benchmark(commands, stop::get, { message ->
                            update { if (!stopping) status = message }
                        }, ::request)
                    } else {
                        while (!stop.get()) {
                            try {
                                if (capture!=null) fullTrip(transport.commands,transport.session,capture,stop::get,
                                    { message -> update { if (!stopping) status=message } },
                                    SystemClock::elapsedRealtime,{ dashboardMetrics },additional.keys) { cmd,stage ->
                                        request(cmd,stage,Long.MAX_VALUE)
                                    }
                                else recordTrip(transport.commands, compare, stop::get, { message ->
                                    update { if (!stopping) status = message }
                                }, SystemClock::elapsedRealtime, transport.session, { dashboardMetrics }, additional.keys, transport.memory, selectedResearch) { cmd, stage ->
                                    request(cmd, stage, Long.MAX_VALUE)
                                }
                                transport.configure(false)
                            } catch (_: TransportLost) {
                                if (stop.get()) break
                                referenceTimes.clear()
                                approved?.gap()
                                gaps++
                                consecutiveMisses = 0
                                events?.mark("Scanner gap")
                                events?.drain(eventCsv)
                                guard.gap()
                                stream.gap()
                                comparison?.gap()
                                monitor?.gap()
                                fuel?.gap()
                                update { dropTransport(); window.clear(); live = emptyMap() }
                                val next = if (!reconnectEnabled || ++consecutiveGaps > 3 ||
                                    initialSession?.pair?.key == null) null else recover(stop)
                                if (next == null) {
                                    if (!stop.get()) endReason = when {
                                        !reconnectEnabled -> "Partial recording saved · reconnect disabled"
                                        initialSession?.pair?.key == null -> "Partial recording saved · unverified vehicle identity"
                                        else -> "Partial recording saved · scanner unavailable"
                                    }
                                    stop.set(true)
                                    break
                                }
                                if (!sameRecordingSource(initialSession?.pair,next.session?.pair)) {
                                    update { dropTransport() }
                                    endReason = "Drive interrupted · vehicle and scanner could not be verified"
                                    stop.set(true)
                                    break
                                }
                                next.memory.rejected.addAll(transport.memory.rejected)
                                transport = next
                                events?.mark("Scanner reconnected")
                                events?.drain(eventCsv)
                                update {
                                    reconnecting = false
                                    if (!stopping) status = "Recording resumed"
                                }
                            }
                        }
                    }
                }
                if (phone && performance!=null) runCatching {
                    reports.mkdirs()
                    File(reports,"$prefix.txt").writeText(options + "\n" + performance.report() + capture?.summary().orEmpty())
                }.onFailure { update { storageError = true } }
                if (test == null && (phase != null || timed)) {
                    reports.mkdirs()
                    File(reports, "$prefix.txt").writeText(result)
                }
                if (counts != null) {
                    File(reports,"$prefix-commands.csv").writeText(counts.csv(false))
                    if (share != null) File(reports,"$prefix-filtered-commands.csv").writeText(counts.csv(true))
                }
                bytes?.close()
                pairs?.close()
                recorder?.finish()
                if (recorder?.failed == true) endReason += " · incomplete phone data"
                runCatching { events?.drain(eventCsv) }.onFailure { endReason += " · incomplete event log" }
                if (stats.isNotEmpty()) runCatching { sessionStore.saveStats(sessionName,stats) }
                    .onFailure { update { storageError = true } }
                captureEnd = clock.utc(SystemClock.elapsedRealtime())
                closed = true
                if (compress) {
                    update { stopping = true; status = "Saving motion logs…" }
                    for (part in parts.filter { it.isMotionLog() && it.isFile }) {
                        if (!compressMotion(part, context.cacheDir)) endReason += " · kept ${part.nameWithoutExtension.substringAfterLast('-')} CSV"
                    }
                }
                if (!phone) update {
                    recording = false
                    markedTest = false
                    markerLog = null
                    if (phase == "before" || phase == "after" || phase == "faults") {
                        if (scanComplete) {
                            if (phase == "before") saveCycle(DiagnosticCycle(file.name, additional = additional))
                            else if (phase == "after" && initialCycle != null && initialCycle.drive.isNotEmpty() && !initialCycle.complete)
                                saveCycle(initialCycle.copy(after = file.name))
                        }
                        latestSnapshot = result
                        history.edit().putString("standardScan", result).apply()
                    }
                    stopping = false
                    benchmarking = false
                    diagnosing = false
                    window.finishDiagnostics()
                    resetPreview()
                    if (phase != null) {
                        lastDiagnostics = result
                        history.edit().putString("diagnostics", result).apply()
                    }
                    if (timed) {
                        lastBenchmark = "${file.name}\n\n$result"
                        history.edit().putString("benchmark", lastBenchmark).apply()
                    }
                    status = when {
                        run != null || marked -> result.substringAfter('\n').substringBefore('\n')
                        phase != null -> if ("Stopped" in result) "Incomplete scan · Check parked status" else "Snapshot saved"
                        timed -> result.lineSequence().firstOrNull().orEmpty()
                        else -> endReason
                    }
                }
            } catch (e: IOException) {
                endReason = "Recording interrupted · ${e.message}"
                update {
                    val operation = if (timed) "Benchmark" else "Recording"
                    disconnect("$operation interrupted: ${e.message}")
                }
            } catch (_: SecurityException) {
                endReason = "Recording interrupted · permission lost"
                update { disconnect("Access lost. Check Bluetooth permissions.") }
            } finally {
                runCatching { eventFile?.let { events?.drain(it) } }
                runCatching { bytes?.close() }
                runCatching { pairs?.close() }
                recorder?.close()
                if (phone && !closed && sessionName.isNotEmpty()) {
                    runCatching { recoverRecording(logs,reports,sessionName) }
                        .onFailure { endReason += " · CSV recovery failed" }
                }
                if (batch.changed.isNotEmpty() && (scanComplete || timed || closed && (phone || test != null || marked))) {
                    val key = initialSession?.pair?.key
                    if (key != null) runCatching { store.save(key,batch) }.onFailure { update { storageError = true } }
                    val snapshot = batch.snapshot()
                    update {
                        if (tuning === initialSession || key != null && tuning?.pair?.key == key) {
                            for (id in batch.changed) {
                                if (snapshot[id]?.outcome == "validated") {
                                    polling.retired.remove(id)
                                    polling.failures.remove(id)
                                    polling.retry.remove(id)
                                }
                            }
                            evidence = snapshot
                            excluded = snapshot.filterValues { it.unsupported }.keys
                        }
                    }
                }
                val files = logs.list()?.sortedDescending().orEmpty()
                if (phone && serviceError) endReason = "Recording interrupted · background service stopped"
                if (sessionName in files) runCatching {
                    sessionStore.finish(sessionName,captureEnd ?: clock.utc(SystemClock.elapsedRealtime()),
                        if (closed) endReason else "Interrupted",gaps,fuel)
                    if (guided && closed && receivedDriveData && initialCycle != null)
                        sessionStore.link(initialCycle.copy(drive=sessionName))
                    if (phase == "after" && scanComplete && initialCycle != null && !initialCycle.complete)
                        sessionStore.link(initialCycle.copy(after=sessionName))
                }.onFailure { update { storageError = true } }
                if (phone) {
                    if (!closed && endReason == "Recording saved") endReason = "Recording interrupted · check saved files"
                    if (capture!=null) endReason += " · " + capture.summary().lineSequence().first()
                    if (gaps > 0) endReason += " · $gaps scanner gaps"
                    val edit = history.edit().remove("openLog").putString("sessionResult", endReason)
                    if (sessionName in files) edit.putString("result:$sessionName", if (phoneOnly) endReason else "$endReason · $misses/$attempts OBD requests missing")
                    edit.commit()
                }
                main.post {
                    sessions = files
                    if (phone && stopRequested === stop) {
                        if (guided && closed && receivedDriveData && initialCycle != null &&
                            sessionName in sessions && socket != null &&
                            (socket === link || (initialSession?.pair?.key != null &&
                                initialSession.pair.key == tuning?.pair?.key))) {
                            saveCycle(initialCycle.copy(drive = sessionName))
                        }
                        reconnecting = false
                        liveSession = false
                        captureProgress = null
                        window.endTrip()
                        recovery = null
                        recording = false
                        stopping = false
                        lastSession = endReason
                        context.stopService(serviceIntent)
                        markerLog = null
                        if (autoStopped || !visible || !closed || socket == null || !ecuResponding) disconnect()
                        else resetPreview()
                        status = endReason
                    }
                }
            }
        }
    }

    fun stopRecording() {
        if (!recording || stopping) return
        stopping = true
        stopRequested.set(true)
        recovery?.let {
            it.complete(null)
            recovery = null
            dropTransport()
        }
        status = "Finishing current request…"
        // Do not allow a blocked adapter write to hold a stopped trip open.
        val owner = stopRequested
        main.postDelayed({
            if (liveSession && stopRequested === owner && stopping && !phoneOnlySession) dropTransport()
        }, 3000)
    }

    internal fun recordingResult(name: String) = history.getString("result:$name", null)

    internal fun analyse(name: String, settings: TripSettings, done: (String) -> Unit) {
        if (name !in sessions || !isTrip(name)) return
        thread(name = "Trip-summary") {
            val report = try {
                tripReport(File(logs, name), settings)
            } catch (_: IOException) {
                "Could not read this recording."
            }
            main.post { done(report) }
        }
    }

    internal fun readReport(name: String, raw: Boolean): String {
        if (name !in sessions) return "File unavailable"
        val file = if (raw) File(logs, name) else File(reports, name.removeSuffix(".csv") + ".txt")
        return runCatching {
            file.bufferedReader().use { reader ->
                val chars = CharArray(64000)
                val length = reader.read(chars)
                if (length <= 0) "Empty file" else String(chars, 0, length) +
                    if (reader.read() >= 0) "\nPreview limited. Export to view the complete file." else ""
            }
        }.getOrDefault("No saved summary. Open the raw CSV for captured replies.")
    }

    fun canFilter(name: String) = "-hyundai-All" in name && name in sessions && File(reports, name).isFile

    internal fun exportParts(name: String, filtered: Boolean = false): List<File> {
        if (name !in sessions || (filtered && !canFilter(name))) return emptyList()
        val base = name.removeSuffix(".csv")
        return buildList {
            add(File(if (filtered) reports else logs, name))
            if (isTrip(name)) {
                for (kind in listOf("gps", "accel", "gyro")) {
                    val csv = File(logs, "$base-$kind.csv")
                    val packed = File(csv.path + ".gz")
                    if (csv.isFile) add(csv)
                    else if (csv.isMotionLog() && packed.isFile) add(packed)
                }
            }
            File(reports, "$base.txt").takeIf { it.isFile }?.let { add(it) }
            for (kind in listOf("events", "blocks", "pairs", if (filtered) "filtered-commands" else "commands"))
                File(reports, "$base-$kind.csv").takeIf { it.isFile }?.let { add(it) }
        }
    }

    internal fun clearExportStatus() {
        if (!managingFiles) exportStatus = ""
    }

    internal fun export(files: List<File>, destination: Uri, numericOnly: Boolean = false) {
        if (files.isEmpty() || managingFiles) return
        managingFiles = true
        exportStatus = "Saving…"
        thread(name = "Recording-export") {
            val result = runCatching {
                val output = context.contentResolver.openOutputStream(destination) ?: throw IOException()
                output.use {
                    if (numericOnly) writeMeasurements(files.single(), it)
                    else writeRecordingFiles(files, it)
                }
            }
            main.post {
                managingFiles = false
                exportStatus = when {
                    numericOnly && result.exceptionOrNull() is IllegalArgumentException -> "No numeric standard measurements to export."
                    result.isFailure -> "Export failed. Try another location."
                    files.size > 1 -> "Exported ZIP · ${files.size} files"
                    else -> "Exported ${files.single().exportName.substringAfterLast('.').uppercase()}"
                }
            }
        }
    }

    internal fun deleteRecording(name: String, done: (Boolean) -> Unit) {
        deleteRecordings(setOf(name), false) { done(name in it) }
    }

    internal fun deleteRecordings(names: Set<String>, motionOnly: Boolean, done: (Set<String>) -> Unit) {
        if (managingFiles || recording || pendingStart || names.any { it !in sessions || !isRecording(it) }) {
            done(emptySet())
            return
        }
        managingFiles = true
        thread(name = "Recording-delete") {
            val removed = mutableSetOf<String>()
            val completed = names.filterTo(mutableSetOf()) { name ->
                runCatching {
                    val parts = if (motionOnly) exportParts(name).filter { it.isMotionLog() }
                        else (exportParts(name) + exportParts(name, filtered = true)).distinct()
                    // Delete the primary last so interrupted operations can be retried.
                    parts.isNotEmpty() && parts.asReversed().all { file ->
                        (!file.exists() || file.delete()).also { ok ->
                            if (ok && file.parentFile == logs) removed.add(file.name)
                        }
                    }
                }.getOrDefault(false)
            }
            if (!motionOnly) completed.forEach { runCatching { sessionStore.remove(it) } }
            main.post {
                sessions = sessions.filterNot { it in removed }
                if (cycle?.files?.any { it in removed } == true) saveCycle(null)
                if (!motionOnly) for (name in completed) {
                    val edit = history.edit().remove("result:$name")
                    if (latestSnapshot.lineSequence().first() == name) {
                        latestSnapshot = ""
                        edit.remove("standardScan")
                    }
                    if (lastDiagnostics.lineSequence().first() == name) {
                        lastDiagnostics = ""
                        edit.remove("diagnostics")
                    }
                    if (lastBenchmark.lineSequence().first() == name) {
                        lastBenchmark = ""
                        edit.remove("benchmark")
                    }
                    for (test in Experiment.entries) {
                        val key = "previous-${test.name}"
                        if (history.getString("$key-file", null) == name) edit.remove(key).remove("$key-file")
                    }
                    edit.apply()
                }
                managingFiles = false
                done(completed)
            }
        }
    }

    private fun timeout(ms: Long, message: String) {
        cancelTimeout()
        deadline = Runnable { linkFailed(message) }.also { main.postDelayed(it, ms) }
    }

    private fun cancelTimeout() {
        deadline?.let { main.removeCallbacks(it) }
        deadline = null
    }

    fun disconnect(message: String = "Disconnected") {
        if (liveSession) {
            stopRecording()
            linkFailed(message)
            return
        }
        cancelTimeout()
        val old = socket ?: return
        main.removeCallbacks(heartbeat)
        tuning=null
        failure = message.takeUnless { it == "Disconnected" }
        ecuResponding = false
        engineRunning = null
        missingRpm = 0
        protocol = ""
        pollBusy = false
        pendingStart = false
        deferred = null
        markedTest = false
        markerLog = null
        preview = null
        window.clear()
        socket = null
        diagnosing = false
        benchmarking = false
        stopRequested.set(true)
        prompts.close()
        recording = false
        stopping = false
        targets = emptyList()
        scanning = false
        active = false
        status = message
        runCatching { old.close() }
    }
}

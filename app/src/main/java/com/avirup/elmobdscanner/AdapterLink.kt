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
import java.io.File
import android.net.Uri
import java.util.concurrent.atomic.AtomicBoolean
import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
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
    private val logs = File(context.filesDir, "sessions")
    var sessions by mutableStateOf(logs.list()?.sortedDescending().orEmpty())
        private set
    var exportStatus by mutableStateOf("")
        private set
    private var prompts = ArrayBlockingQueue<String>(2)
    private val history = context.getSharedPreferences("discovery", Context.MODE_PRIVATE)
    var profile by mutableStateOf(Profile.entries.find { it.name == history.getString("profile", "") } ?: Profile.Driving)
        private set
    var validCounts by mutableStateOf(emptyMap<String, Int>())
        private set
    var startedAt by mutableLongStateOf(0L)
        private set
    var scanExportStatus by mutableStateOf("")
        private set
    var saved by mutableStateOf(history.getString("last", "").orEmpty()
        .replace("Protocol: AUTO, (A6)", "Protocol: $CAN_6 (A6)"))
        private set

    fun chooseProfile(value: Profile) {
        if (recording) return
        profile = value
        history.edit().putString("profile", value.name).apply()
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

    fun refresh() {
        if (active) return
        devices = emptyList()
        needsAccess = Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (needsAccess) {
            status = "Allow Nearby devices to list paired adapters."
            return
        }
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            status = when {
                adapter == null -> "Bluetooth unavailable on this phone."
                !adapter.isEnabled -> "Turn on Bluetooth in Settings."
                else -> {
                    devices = adapter.bondedDevices.map {
                        PairedAdapter("${it.name ?: "Unnamed"} · ${it.address.takeLast(5)}", it)
                    }.sortedBy { it.label }
                    selected = devices.find { it.device == selected?.device }
                    if (devices.isEmpty()) "Pair the scanner in Bluetooth settings first."
                    else if (selected == null) "Choose the scanner paired with this phone."
                    else "Disconnected"
                }
            }
        } catch (_: SecurityException) {
            needsAccess = true
            status = "Check Nearby devices permission in App settings."
        }
    }

    fun select(adapter: PairedAdapter) {
        if (active) return
        selected = adapter
        live = emptyMap()
        reply = ""
        report = ""
        transcript = ""
        status = "Ready to connect"
    }

    fun connect() {
        val device = selected?.device ?: return
        if (active) return
        reply = ""
        val link = try {
            device.createRfcommSocketToServiceRecord(spp)
        } catch (_: SecurityException) {
            refresh()
            return
        } catch (_: IOException) {
            status = "Cannot open Bluetooth Classic. Check pairing and refresh."
            return
        }
        socket = link
        targets = emptyList()
        live = emptyMap()
        report = ""
        transcript = ""
        val responses = ArrayBlockingQueue<String>(2)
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
                    }
                }
                failure = "Bluetooth connection lost."
                // Keep a single reader so disconnects are observed even between scans.
                response.clear()
                while (true) {
                    val byte = input.read()
                    if (byte < 0 || response.length >= 8192) throw IOException()
                    if (byte == '>'.code) {
                        if (!responses.offer(response.toString())) throw IOException()
                        response.clear()
                    } else response.append(byte.toChar())
                }
            } catch (_: IOException) {
                // Use the current operation's message below.
            } catch (_: SecurityException) {
                failure = "Bluetooth access lost. Check Nearby devices permission."
            } finally {
                main.post { if (socket === link) disconnect(failure) }
            }
        }
    }

    fun scan() {
        val link = socket ?: return
        if (reply.isBlank() || scanning || recording) return
        targets = emptyList()
        scanExportStatus = ""
        live = emptyMap()
        val responses = prompts
        responses.clear()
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
                val summary = discover(advertised) { command ->
                    val seconds = if (command == "0100") 35L else 10L
                    update {
                        status = "Reading $command…"
                        timeout(seconds * 1000 + 1000, "$command timed out. Reconnect to retry.")
                    }
                    val start = SystemClock.elapsedRealtime()
                    link.outputStream.write("$command\r".toByteArray(Charsets.US_ASCII))
                    val raw = responses.poll(seconds, TimeUnit.SECONDS)
                        ?: throw IOException("$command timed out")
                    val elapsed = SystemClock.elapsedRealtime() - start
                    log.append("$command · $elapsed ms\n$raw>\n\n")
                    val snapshot = log.toString()
                    update { transcript = snapshot }
                    raw
                }
                update {
                    cancelTimeout()
                    scanning = false
                    status = "Connected · Discovery finished"
                    report = summary
                    targets = advertised.filter { it in names }
                    if (advertised.isNotEmpty()) {
                        saved = "${java.util.Date()} · ${selected?.label}\n$summary\n\n$transcript"
                        history.edit().putString("last", saved).apply()
                        scanExportStatus = ""
                    } else status = "No support map · Previous saved report retained"
                }
            } catch (e: IOException) {
                update { disconnect("Scan stopped: ${e.message}. Reconnect to retry.") }
            } catch (_: SecurityException) {
                update { disconnect("Bluetooth access lost. Check Nearby devices permission.") }
            }
        }
    }

    var benchmarking by mutableStateOf(false)
        private set
    var lastBenchmark by mutableStateOf(history.getString("benchmark", "").orEmpty())
        private set

    fun startRecording() = record(false)
    fun startBenchmark() = record(true)

    private fun record(timed: Boolean) {
        val link = socket ?: return
        if (recording || scanning || targets.isEmpty()) return
        if (timed && 0x0C !in targets) return
        benchmarking = timed
        val responses = prompts
        responses.clear()
        val stop = AtomicBoolean()
        stopRequested = stop
        val commands = targets.sortedBy { if (it == 12 || it == 13) 0 else 1 }
            .map { "01" + hex(it) } + "ATRV"
        live = emptyMap()
        recording = true
        stopping = false
        val mode = profile
        startedAt = SystemClock.elapsedRealtime()
        validCounts = emptyMap()
        status = if (timed) "Starting benchmark…" else "Recording · ${mode.title}"
        exportStatus = ""
        thread(name = "ELM-live") {
            fun update(action: () -> Unit) {
                main.post { if (socket === link && stopRequested === stop) action() }
            }
            try {
                logs.mkdirs()
                val stamp = java.time.Instant.now().toString().replace(':', '-')
                val file = File(logs, "Eon-$stamp" + if (timed) "-benchmark.csv" else "-${mode.name}.csv")
                var result = ""
                file.bufferedWriter().use { writer ->
                    writer.write(Transaction.HEADER)
                    fun request(command: String, stage: String, deadlineMs: Long): Transaction {
                        val start = SystemClock.elapsedRealtime()
                        update { timeout(12_000, "$command stalled. Reconnect to retry.") }
                        val raw = try {
                            link.outputStream.write("$command\r".toByteArray(Charsets.US_ASCII))
                            responses.poll(10, TimeUnit.SECONDS)?.takeUnless { it.isEmpty() && stop.get() }
                        } catch (_: IOException) {
                            stop.set(true)
                            null
                        }
                        val end = SystemClock.elapsedRealtime()
                        val samples = if (raw != null) readings(command, raw) else listOf(
                            Reading(names[command.drop(2).toIntOrNull(16)] ?: "Adapter voltage",
                                "Unknown", "", "", if (stop.get()) "Interrupted" else "Timeout")
                        )
                        val transaction = Transaction(command, start, end,
                            if (raw == null) "" else "$raw>", samples)
                        transaction.appendTo(writer, if (end > deadlineMs) "$stage-late" else stage)
                        update {
                            cancelTimeout()
                            if (!timed) {
                                live = live + (command to transaction)
                                if (samples.any { it.quality == "valid" }) {
                                    validCounts = validCounts + (command to (validCounts.getOrDefault(command, 0) + 1))
                                }
                            }
                        }
                        if (raw == null) throw IOException(if (stop.get()) "Link interrupted" else "$command timed out")
                        return transaction
                    }
                    if (timed) {
                        result = benchmark(commands, stop::get, { message ->
                            update { if (!stopping) status = message }
                        }, ::request)
                    } else {
                        val polling = Polling(commands, mode)
                        while (!stop.get()) {
                            val command = polling.next(SystemClock.elapsedRealtime())
                            if (command == null) {
                                Thread.sleep(100)
                                continue
                            }
                            polling.accept(request(command, "live", Long.MAX_VALUE))
                        }
                    }
                }
                update {
                    recording = false
                    stopping = false
                    benchmarking = false
                    if (timed) {
                        lastBenchmark = "${file.name}\n\n$result"
                        history.edit().putString("benchmark", lastBenchmark).apply()
                    }
                    status = if (timed) "Connected · Benchmark ended" else "Connected · Recording saved"
                }
            } catch (e: IOException) {
                update {
                    val operation = if (timed) "Benchmark" else "Recording"
                    disconnect("$operation interrupted: ${e.message}")
                }
            } catch (_: SecurityException) {
                update { disconnect("Access lost. Check Bluetooth permissions.") }
            } finally {
                val files = logs.list()?.sortedDescending().orEmpty()
                main.post { sessions = files }
            }
        }
    }

    fun stopRecording() {
        stopping = true
        stopRequested.set(true)
        status = "Finishing current request…"
    }

    fun export(name: String, destination: Uri) {
        if (name !in sessions) return
        exportStatus = "Saving CSV…"
        thread(name = "CSV-export") {
            val result = runCatching {
                val output = context.contentResolver.openOutputStream(destination) ?: throw IOException()
                output.use { out -> File(logs, name).inputStream().use { it.copyTo(out) } }
            }
            main.post { exportStatus = if (result.isSuccess) "CSV exported" else "Export failed. Try another location." }
        }
    }

    private fun timeout(ms: Long, message: String) {
        cancelTimeout()
        deadline = Runnable { disconnect(message) }.also { main.postDelayed(it, ms) }
    }

    private fun cancelTimeout() {
        deadline?.let { main.removeCallbacks(it) }
        deadline = null
    }

    fun disconnect(message: String = "Disconnected") {
        cancelTimeout()
        val old = socket ?: return
        socket = null
        benchmarking = false
        stopRequested.set(true)
        prompts.offer("")
        recording = false
        stopping = false
        targets = emptyList()
        scanning = false
        active = false
        status = message
        runCatching { old.close() }
    }
}

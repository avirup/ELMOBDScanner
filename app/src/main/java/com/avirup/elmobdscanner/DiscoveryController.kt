package com.avirup.elmobdscanner

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import kotlin.concurrent.thread

// Owns the connected vehicle and its evidence. Publish worker results only for the
// same physical connection that acquired the discovery lease.
internal class DiscoveryController(
    context: Context,
    private val history: SharedPreferences,
    private val recordings: RecordingRepository,
    private val diagnostics: DiagnosticsController,
    private val dispatcher: OperationDispatcher,
    private val vehicles: VehicleTests
) {
    private val main = Handler(Looper.getMainLooper())
    var report by mutableStateOf("")
        private set
    var transcript by mutableStateOf("")
        private set
    var scanning by mutableStateOf(false)
        private set
    var targets by mutableStateOf(emptyList<Int>())
        private set
    var saved by mutableStateOf(history.getString("last", "").orEmpty()
        .replace("Protocol: AUTO, (A6)", "Protocol: $CAN_6 (A6)"))
        private set
    var protocol by mutableStateOf("")
        private set
    internal var tuning by mutableStateOf<TuneSession?>(null)
        private set
    val store = CapabilityStore(context.applicationContext)
    private var storageError by mutableStateOf(false)
    private var legacyEvidence by mutableStateOf(emptyMap<String,Evidence>())
    var evidence by mutableStateOf(emptyMap<String,Evidence>())
        private set
    private var excluded by mutableStateOf(emptySet<String>())
    private val noData = mutableMapOf<String,Int>()
    internal val selectable get() = targets.filter { "01"+hex(it) !in excluded }
    private val pairingStore = PairingStore(store,history) { main.post { storageError = true } }
    private var vehicleMatch by mutableStateOf<VehicleMatch?>(null)
    internal val match get() = vehicleMatch
    private var blockHistory by mutableStateOf(emptyMap<String,List<BlockEvidence>>())
    private val ranking get() = rankBlocks(vehicleMatch?.manufacturer.orEmpty(),
        diagnostics.researchPlan.references,blockHistory)
    internal val parkedPlan get() = diagnostics.researchPlan.let { plan ->
        val order = ranking.map { it.candidate.command }
        plan.copy(blocks=plan.blocks.sortedBy { order.indexOf(it) })
    }
    internal fun parkedScope() = parkedPlan.parkedScope(targets,ranking)
    internal val eon get() = vehicleMatch?.manufacturer?.isNotEmpty() == true
    internal fun capabilityReport() = buildString {
        val pair = tuning?.pair
        appendLine("Definitions · ${pair?.definitions?.id ?: "obd"}")
        if (pair != null) {
            appendLine("CAN ${pair.bus} · ECU ${pair.ecu} · ${pair.calibration ?: "unknown calibration"}")
            appendLine("Adapter · ${pair.firmware}")
        }
        if (storageError) appendLine("Capability storage unavailable · results may be temporary")
        if (pair?.key == null) appendLine("Connection only · no verified pairing")
        vehicleMatch?.let { append(it.describe(ranking)) }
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
            appendLine("$cmd · $state · ${e.successes}/${e.checks} · " +
                "${e.elapsed/e.checks} ms mean · ${e.worstMs} ms max")
            appendLine(java.util.Date(e.checked).toString())
        }
    }

    var advertisedPids = emptySet<Int>()
        private set
    var polling = PollMemory()
        private set

    fun clearReport() {
        report = ""
        transcript = ""
    }

    fun connecting() {
        targets = emptyList()
        clearReport()
    }

    fun clearVehicle(disconnected: Boolean) {
        vehicleMatch = null
        vehicles.connected(null)
        tuning = null
        scanning = false
        targets = emptyList()
        if (disconnected) protocol = ""
    }

    fun storageFailed() { storageError = true }

    fun replaceHistory(pair: Pairing, rows: Map<String, List<BlockEvidence>>) {
        if (vehicleMatch?.pair == pair) blockHistory = rows
    }

    fun filesRemoved(removed: Set<String>) {
        if (removed.isNotEmpty()) blockHistory = blockHistory.mapValues { (_, rows) ->
            rows.filterNot { it.session in removed }
        }
    }

    fun updateAvailability(tx: Transaction) {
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
    }

    fun publishEvidence(run: CaptureExecution) {
        val current = run.session
        val config = current.options
        val op = config.operation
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
            current.name in recordings.sessions && target != null && target.pair == config.initialSession?.pair) {
            config.initialSession.tune?.takeIf { it != target.tune }?.let { plan ->
                target.memory.verified(plan)
                target.save(plan)
            }
        }
    }

    internal fun forgetTuning(bluetooth: ConnectionController, preview: LivePreview) {
        if (!dispatcher.occupied && !preview.pollBusy && !scanning) {
            tuning?.save(null)
            polling.rejected.clear()
            tuning?.memory?.rejected?.clear()
            bluetooth.showStatus("Default polling restored")
            preview.resetPreview()
        }
    }

    fun retryDiscovery(bluetooth: ConnectionController, preview: LivePreview) {
        if (dispatcher.pending != null) {
            dispatcher.deny(Refusal.PENDING)
            return
        }
        val result = scan(bluetooth, preview)
        if (result is Admission.Denied) dispatcher.deny(result.reason)
    }

    fun scan(bluetooth: ConnectionController, preview: LivePreview): Admission {
        val link = bluetooth.connection ?: return Admission.Denied(Refusal.CONNECTION)
        if (bluetooth.reply.isBlank() || scanning ||
            (dispatcher.active != null && !bluetooth.recovering) || preview.pollBusy)
            return Admission.Denied(Refusal.LEASE)
        val lease = link.acquire(ScannerOwner.DISCOVERY) ?: return Admission.Denied(Refusal.LEASE)
        preview.prepareDiscovery()
        protocol = ""
        targets = emptyList()
        recordings.clearScanExportStatus()
        vehicleMatch = null
        vehicles.connected(null)
        tuning = null
        val address = bluetooth.selected?.device?.address.orEmpty()
        scanning = true
        clearReport()
        thread(name = "ELM-discovery") {
            val log = StringBuilder()
            fun update(action: () -> Unit) {
                main.post { if (bluetooth.connection === link) action() }
            }
            try {
                fun exchange(command: String, privateId: Boolean): String {
                    update { bluetooth.showStatus("Reading $command…") }
                    val response = lease.exchange(command, if (command == "0100") 35_000 else 10_000)
                    val raw = response.raw
                    val elapsed = response.latencyMs
                    if (privateId) return raw
                    log.append("$command · $elapsed ms\n$raw>\n\n")
                    val snapshot = log.toString()
                    update { transcript = snapshot }
                    return raw
                }
                val match = matchVehicle(if (BuildConfig.DIAGNOSTICS) address else "",::exchange)
                lease.release()
                val advertised = match.advertised
                val summary = match.summary
                val ranked = runCatching { recordings.sessionStore.blockEvidence(match.pair) }
                val (session,memory,prior,legacy,failed) = pairingStore.restore(match)
                update {
                    preview.window.clear()
                    storageError = failed || ranked.isFailure
                    blockHistory = ranked.getOrDefault(emptyMap())
                    polling = memory
                    legacyEvidence = legacy
                    evidence = prior
                    noData.clear()
                    excluded = prior.filterValues { it.unsupported }.keys
                    vehicleMatch = match
                    if (BuildConfig.DIAGNOSTICS) vehicles.connected(match)
                    tuning = session
                    advertisedPids = advertised.toSet()
                    diagnostics.restore(session?.pair?.key, recordings.sessions)
                    scanning = false
                    bluetooth.showStatus("Connected · Discovery finished")
                    report = summary
                    targets = advertised.filter { it in names }
                    if (advertised.isNotEmpty()) {
                        protocol = summary.lineSequence().first().removePrefix("Protocol: ")
                        preview.discoveryReady()
                        saved = "${java.util.Date()} · ${bluetooth.selected?.label}\n$summary\n\n$transcript"
                        history.edit().putString("last", saved).apply()
                        recordings.clearScanExportStatus()
                    } else bluetooth.showStatus("No support map · Previous saved report retained")
                    bluetooth.discoveryFinished(link)
                }
            } catch (e: IOException) {
                update { bluetooth.linkFailed("Scan stopped: ${e.message}. Reconnect to retry.") }
            } catch (_: SecurityException) {
                update { bluetooth.linkFailed("Bluetooth access lost. Check Nearby devices permission.") }
            }
        }
        return Admission.Started
    }
}

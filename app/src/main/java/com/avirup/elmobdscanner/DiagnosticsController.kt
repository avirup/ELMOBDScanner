package com.avirup.elmobdscanner

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Application-scoped diagnostic state. No transport, writer or independent polling job.
internal class DiagnosticsController(
    private val history: SharedPreferences,
    private val dispatcher: OperationDispatcher,
    private val pairing: () -> Pairing?
) {
    val active get() = (dispatcher.active?.options?.operation ?: dispatcher.pending)?.diagnostic == true
    val window = LiveWindow()
    var progress by mutableStateOf<CaptureProgress?>(null)
        private set
    var cycle by mutableStateOf<DiagnosticCycle?>(null)
        private set
    var latestSnapshot by mutableStateOf(history.getString("standardScan", "").orEmpty())
        private set
    var lastBenchmark by mutableStateOf(history.getString("benchmark", "").orEmpty())
        private set
    var lastDiagnostics by mutableStateOf(history.getString("diagnostics", "").orEmpty())
        private set

    fun restore(key: String?, sessions: List<String>) {
        cycle = key?.let { DiagnosticCycle.restore(history.getString("cycle-$it", null), sessions) }
    }

    private fun saveCycle(value: DiagnosticCycle?) {
        cycle = value
        pairing()?.key?.let { key ->
            history.edit().putString("cycle-$key", value?.encode()).apply()
        }
    }
    fun resetCycle() {
        if (!dispatcher.occupied) saveCycle(null)
    }

    var compareEon by mutableStateOf(BuildConfig.DIAGNOSTICS && history.getBoolean("researchComparison", false))
        private set

    var fullHyundai by mutableStateOf(BuildConfig.DIAGNOSTICS && history.getBoolean("fullHyundai", false))
        private set
    fun setFullCapture(enabled: Boolean) {
        if (dispatcher.occupied || !BuildConfig.DIAGNOSTICS) return
        fullHyundai = enabled
        history.edit().putBoolean("fullHyundai", enabled).apply()
    }

    var researchPlan by mutableStateOf(ResearchPlan(activeBlocks, emptyList()))
    fun startResearch(plan: ResearchPlan) = dispatcher.request(CaptureOperation.Research(plan.frozen()))

    fun toggleComparison(value: Boolean) {
        if (dispatcher.occupied || !BuildConfig.DIAGNOSTICS) return
        compareEon = value
        history.edit().putBoolean("researchComparison", value).apply()
    }

    fun startHyundai(test: Experiment, condition: String) = dispatcher.request(CaptureOperation.Manufacturer(test, condition))
    fun startMarked(condition: String) = dispatcher.request(CaptureOperation.Marked(condition))
    fun startSnapshot(before: Boolean, candidates: Boolean = false, standalone: Boolean = false) =
        dispatcher.request(CaptureOperation.Snapshot(when {
            standalone -> CaptureOperation.Scan.QUICK
            before -> CaptureOperation.Scan.BEFORE
            else -> CaptureOperation.Scan.AFTER
        }, candidates))
    fun startDiagnosticDrive(guided: Boolean, streams: DiagnosticStreams = DiagnosticStreams()): Admission {
        val mode = when {
            fullHyundai -> CaptureOperation.DriveMode.FULL
            compareEon && pairing()?.definitions === Definitions.eon -> CaptureOperation.DriveMode.COMPARISON
            else -> CaptureOperation.DriveMode.STANDARD
        }
        if (!guided && mode == CaptureOperation.DriveMode.STANDARD) return dispatcher.deny(Refusal.PLAN)
        val plan = if (mode == CaptureOperation.DriveMode.COMPARISON) researchPlan.frozen()
            else ResearchPlan(activeBlocks, emptyList())
        return dispatcher.request(CaptureOperation.Drive(guided, mode, streams, plan))
    }

    private fun ResearchPlan.frozen() = copy(blocks = blocks.toList(), references = references.toList())

    // The admitted test owns its streams, request list and failure history. Only explicit
    // timing tests get a copy of the pairing's verified strategy.
    fun options(op: CaptureOperation, available: List<String>, advertised: Set<Int>,
                scanner: String, source: TuneSession?, useEon: Boolean): CaptureOptions {
        require(op.diagnostic)
        val drive = op as? CaptureOperation.Drive
        val streams = drive?.streams ?: DiagnosticStreams()
        val plan = drive?.plan ?: (op as? CaptureOperation.Research)?.plan ?: ResearchPlan(activeBlocks, emptyList())
        val commands = when {
            drive == null || drive.guided -> available
            else -> {
                val refs = plan.blocks.flatMap { plan.refs(it, available) }.distinct()
                // Only full capture permits a standard-only fallback without matching references.
                if (refs.isEmpty() && drive.mode == CaptureOperation.DriveMode.FULL)
                    available.filter { it.startsWith("01") }
                else refs
            }
        }
        val local = source?.let {
            val tune = if (op == CaptureOperation.Verify || op is CaptureOperation.Optimize) it.tune else null
            TuneSession(it.pair, tune) {}
        }
        val linked = if (drive?.guided == true || (op as? CaptureOperation.Snapshot)?.kind == CaptureOperation.Scan.AFTER)
            cycle?.let { it.copy(additional = it.additional.toMap()) } else null
        return CaptureOptions(op, streams.gps, streams.accel, streams.gyro, motionHz = 100,
            compress = streams.accel || streams.gyro, retainRaw = true, reconnectEnabled = false,
            autoEnd = false, graceMinutes = 0, commands = commands.toList(), advertised = advertised.toSet(),
            scannerInfo = scanner, initialSession = local, initialMemory = local?.memory ?: PollMemory(),
            initialCycle = linked, selectedResearch = plan, useEon = useEon,
            compare = op is CaptureOperation.Marked || (drive != null && drive.mode != CaptureOperation.DriveMode.STANDARD))
    }

    fun startBenchmark() = dispatcher.request(CaptureOperation.Benchmark)
    fun startLab(tests: Set<LabTest>) = dispatcher.request(CaptureOperation.Lab(PollingLab(tests.toSet())))
    fun verifySchedule() = dispatcher.request(CaptureOperation.Verify)
    fun optimize(extended: Boolean) = dispatcher.request(CaptureOperation.Optimize(extended))

    fun rediscover() = dispatcher.request(OperationRequest.Rediscover)

    fun stop() {
        dispatcher.active?.takeIf { it.options.operation.diagnostic }?.stopRecording()
    }

    fun started(full: Boolean) {
        window.clear()
        progress = if (full) CaptureProgress() else null
    }

    fun updateProgress(value: CaptureProgress) { progress = value }

    // Called once after the writer has closed and the repository has published the files.
    fun finished(run: CaptureExecution, sessions: List<String>, connected: Boolean): String? {
        progress = null
        val current = run.session
        val config = current.options
        val name = current.name
        val cycleAtStart = config.initialCycle
        if (current.partial || name !in sessions) return null
        if (run.driveComplete && cycleAtStart != null && connected) saveCycle(cycleAtStart.copy(drive = name))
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
        if (!config.operation.background) {
            if (config.timed) {
                lastBenchmark = "$name\n\n${run.result}"
                history.edit().putString("benchmark", lastBenchmark).apply()
            } else {
                lastDiagnostics = run.result
                history.edit().putString("diagnostics", lastDiagnostics).apply()
            }
            return when {
                config.scan != null -> if (run.scanComplete) "Snapshot saved" else "Incomplete scan · Check parked status"
                config.timed -> run.result.lineSequence().firstOrNull().orEmpty()
                else -> run.result.substringAfter('\n').substringBefore('\n')
            }
        }
        return null
    }

    fun filesRemoved(removed: Set<String>, deleted: Set<String>) {
        if (cycle?.files?.any { it in removed } == true) saveCycle(null)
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
}

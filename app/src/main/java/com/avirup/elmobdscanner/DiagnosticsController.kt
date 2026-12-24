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

    // The newest unfinished session in saved files. It can belong to a car or scanner
    // that is not connected now, so it is for reading only.
    fun unfinished(sessions: List<String>): DiagnosticCycle? = cycle?.takeUnless { it.complete } ?:
        history.all.filterKeys { it.startsWith("cycle-") }.values
            .mapNotNull { DiagnosticCycle.restore(it as? String, sessions) }
            .filter { !it.complete }.maxByOrNull { it.before.substringAfter('-') }

    private fun saveCycle(value: DiagnosticCycle?) {
        cycle = value
        pairing()?.key?.let { key ->
            history.edit().putString("cycle-$key", value?.encode()).apply()
        }
    }
    fun resetCycle() {
        if (!dispatcher.occupied) saveCycle(null)
    }

    // Builds the immutable operation for a confirmed setup. Null when a vehicle test has no usable file.
    fun operation(setup: TestSetup): OperationRequest? = when (setup.action) {
        TestAction.FaultScan -> CaptureOperation.Snapshot(CaptureOperation.Scan.QUICK, false)
        TestAction.Before -> CaptureOperation.Snapshot(CaptureOperation.Scan.BEFORE, setup.candidates)
        TestAction.After -> CaptureOperation.Snapshot(CaptureOperation.Scan.AFTER, false)
        TestAction.GuidedDrive -> CaptureOperation.Drive(setup.streams)
        TestAction.Rediscover -> OperationRequest.Rediscover
        TestAction.ReadingSurvey, TestAction.EmissionsSurvey, TestAction.IdentitySurvey ->
            CaptureOperation.Surveyed(requireNotNull(setup.action.survey))
        TestAction.Benchmark -> CaptureOperation.Benchmark
        TestAction.PollingTests -> CaptureOperation.Lab(PollingLab(setup.tests.toSet(), setup.blocks))
        TestAction.Verify -> CaptureOperation.Verify
        TestAction.Optimize -> CaptureOperation.Optimize(false)
        TestAction.VehicleTest -> setup.plan?.let { CaptureOperation.VehicleTest(it, setup.streams) }
        TestAction.LongGroups -> CaptureOperation.Optimize(true)
    }

    // Explains a disabled Start. Sends nothing and reserves nothing.
    fun refusal(setup: TestSetup): Refusal? {
        val op = operation(setup) ?: return Refusal.VEHICLE_FILE
        return dispatcher.refusal(op)
    }

    fun start(setup: TestSetup): Admission {
        val op = operation(setup) ?: return dispatcher.deny(Refusal.VEHICLE_FILE)
        val previous = requested
        // Starting can call back before request returns.
        requested = setup
        return dispatcher.request(op).also { if (it is Admission.Denied) requested = previous }
    }
    private var requested: TestSetup? = null

    var outcome by mutableStateOf<TestOutcome?>(null)
        private set
    fun dismissOutcome() { outcome = null }

    // A start that still waits for the preview reply has sent nothing.
    fun cancelPending() {
        if (dispatcher.pending?.diagnostic == true) dispatcher.cancelPending()
    }

    // The admitted test owns its streams, request list and failure history. Only explicit
    // timing tests get a copy of the pairing's verified strategy.
    fun options(op: CaptureOperation, available: List<String>, advertised: Set<Int>,
                scanner: String, source: TuneSession?): CaptureOptions {
        require(op.diagnostic)
        val drive = op as? CaptureOperation.Drive
        val test = op as? CaptureOperation.VehicleTest
        val streams = drive?.streams ?: test?.streams ?: DiagnosticStreams()
        val commands = test?.plan?.standard ?: available
        val local = source?.let {
            val tune = if (op == CaptureOperation.Verify || op is CaptureOperation.Optimize) it.tune else null
            TuneSession(it.pair, tune) {}
        }
        val linked = if (drive != null || (op as? CaptureOperation.Snapshot)?.kind == CaptureOperation.Scan.AFTER)
            cycle?.let { it.copy(additional = it.additional.toMap()) } else null
        return CaptureOptions(op, streams.gps, streams.accel, streams.gyro, motionHz = 100,
            compress = streams.accel || streams.gyro, retainRaw = true, reconnectEnabled = false,
            autoEnd = false, graceMinutes = 0, commands = commands.toList(), advertised = advertised.toSet(),
            scannerInfo = scanner, initialSession = local, initialMemory = local?.memory ?: PollMemory(),
            initialCycle = linked)
    }

    private var cancelled = false
    fun stop() {
        cancelled = endsItself
        dispatcher.active?.takeIf { it.options.operation.diagnostic }?.stopRecording()
    }

    // Stopping a test with its own end point loses its result. Drives and marked
    // recordings run until stopped.
    val endsItself get() = dispatcher.active?.options?.endsItself == true

    fun started() {
        outcome = null
        cancelled = false
        window.clear()
    }

    // Called once after the writer has closed and the repository has published the files.
    fun finished(run: CaptureExecution, sessions: List<String>, connected: Boolean): String? {
        val current = run.session
        val config = current.options
        val name = current.name
        val cycleAtStart = config.initialCycle
        val setup = requested
        requested = null
        val headline = when {
            current.partial -> current.endReason
            run.runner != null -> run.runner.headline
            config.scan != null -> "Scan complete"
            config.guided && !run.driveComplete -> "No usable readings · this step is not complete"
            config.timed -> run.result.lineSequence().firstOrNull().orEmpty()
            config.survey != null -> run.result.lineSequence().drop(1).firstOrNull().orEmpty()
            else -> current.endReason
        }
        // Some runners return their stop reason as a report instead of failing.
        val short = current.partial || if (run.runner != null) !run.runner.complete
            else run.result.lineSequence().any { it.startsWith("Stopped") } ||
            config.guided && !run.driveComplete || headline.endsWith("settings retained")
        outcome = TestOutcome(setup, setup?.title ?: config.operation.title, name.takeIf { it in sessions }, when {
            name !in sessions -> TestEnd.Failed
            !short -> TestEnd.Saved
            cancelled -> TestEnd.Cancelled
            else -> TestEnd.Partial
        }, headline)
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
        if (run.runner != null) return headline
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
        if (outcome?.file in removed) outcome = null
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
        edit.apply()
    }
}

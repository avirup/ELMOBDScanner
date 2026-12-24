package com.avirup.elmobdscanner

import java.io.IOException

// Titles and file suffixes are presentation/compatibility details, never dispatch keys.
internal sealed class CaptureOperation(val title: String, val suffix: String = "Driving") {
    data object Trip : CaptureOperation("Live data")
    data object Phone : CaptureOperation("Phone recording")
    class Guided(val mode: DriveMode) : CaptureOperation("Diagnostic drive")
    enum class DriveMode { STANDARD, FULL, COMPARISON }
    data object Full : CaptureOperation("Full proprietary capture")
    data object Comparison : CaptureOperation("Research comparison")
    enum class Scan(val label: String, val fileTag: String) {
        QUICK("Fault scan", "faults"), BEFORE("Before drive", "before"), AFTER("After drive", "after")
    }
    class Snapshot(val kind: Scan, val candidates: Boolean) : CaptureOperation(kind.label, kind.fileTag)
    class Manufacturer(val test: Experiment, val condition: String) :
        CaptureOperation(test.title, "hyundai-${test.name}")
    class Marked(val condition: String) : CaptureOperation("Parked recording", "hyundai-Markers")
    sealed class Trial(title: String, suffix: String) : CaptureOperation(title, suffix)
    data object Benchmark : Trial("Sampling benchmark", "benchmark")
    class Lab(val lab: PollingLab) : Trial("Polling tests", if (lab.includeSurvey) "combined-tests" else "polling-tests")
    class Optimize(val extended: Boolean) : Trial("Optimize polling", "optimizer")
    data object Verify : Trial("Verify polling", "verification")
    class Research(val plan: ResearchPlan) : Trial("Research benchmark", "research")

    val diagnostic get() = this != Trip && this != Phone
    val background get() = this !is Trial && this !is Snapshot && this !is Manufacturer && this !is Marked
    val screen get() = if (diagnostic) "Diagnostics" else "Live data"
    val label get() = when (this) {
        is Manufacturer -> condition
        is Marked -> condition
        else -> ""
    }.filter { it.isLetterOrDigit() || it in " -_" }.take(36).replace(' ', '_')
}

internal data class CaptureOptions(
    val operation: CaptureOperation,
    val gps: Boolean, val accel: Boolean, val gyro: Boolean, val motionHz: Int,
    val compress: Boolean, val retainRaw: Boolean, val reconnectEnabled: Boolean,
    val autoEnd: Boolean, val graceMinutes: Int,
    val commands: List<String>, val advertised: Set<Int>, val scannerInfo: String,
    val initialSession: TuneSession?, val initialMemory: PollMemory, val initialCycle: DiagnosticCycle?,
    val selectedResearch: ResearchPlan, val useEon: Boolean, val compare: Boolean
) {
    val phoneOnly = operation == CaptureOperation.Phone
    val guided = operation is CaptureOperation.Guided
    val full = operation == CaptureOperation.Full || (operation as? CaptureOperation.Guided)?.mode == CaptureOperation.DriveMode.FULL
    val marked = operation is CaptureOperation.Marked
    val timed = operation is CaptureOperation.Trial
    val test = (operation as? CaptureOperation.Manufacturer)?.test
    val scan = (operation as? CaptureOperation.Snapshot)?.kind
    val lab = (operation as? CaptureOperation.Lab)?.lab
    val research = (operation as? CaptureOperation.Research)?.plan
    val verify = operation == CaptureOperation.Verify
    val optimizer = (operation as? CaptureOperation.Optimize)?.let { Optimizer(requireNotNull(initialSession), it.extended) }
    val cachedReadings = if (phoneOnly) emptyList() else initialMemory.snapshots.values.toList()
}

// Acquisition context is independent of connection ownership.
internal data class Acquisition(
    val lease: ScannerConnection.Lease,
    val commands: List<String>,
    val session: TuneSession?,
    val memory: PollMemory
) {
    fun configure(enabled: Boolean) {
        val strategy = if (enabled) session?.tune?.strategy ?: Strategy.Standard else Strategy.Standard
        try {
            lease.configure(strategy, session?.pair?.ecu.orEmpty())
        } catch (e: IOException) {
            if (strategy != Strategy.Standard) session?.save(null)
            throw e
        }
    }
}

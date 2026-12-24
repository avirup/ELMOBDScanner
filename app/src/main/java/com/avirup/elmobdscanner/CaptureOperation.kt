package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.TestMode
import java.io.IOException

// Titles and file suffixes are presentation/compatibility details, never dispatch keys.
internal sealed class CaptureOperation(override val title: String, val suffix: String = "Driving") : OperationRequest {
    data object Trip : CaptureOperation("Live data")
    data object Phone : CaptureOperation("Phone recording")
    class Drive(val guided: Boolean, val mode: DriveMode, val streams: DiagnosticStreams,
                val plan: ResearchPlan) : CaptureOperation(when {
        guided -> "Diagnostic drive"
        mode == DriveMode.FULL -> "Full proprietary capture"
        else -> "Research comparison"
    }) {
        init { require(guided || mode != DriveMode.STANDARD) }
    }
    enum class DriveMode { STANDARD, FULL, COMPARISON }
    enum class Scan(val label: String, val fileTag: String) {
        QUICK("Fault scan", "faults"), BEFORE("Before drive", "before"), AFTER("After drive", "after")
    }
    class Snapshot(val kind: Scan, val candidates: Boolean) : CaptureOperation(kind.label, kind.fileTag)
    class Manufacturer(val test: Experiment, val condition: String) :
        CaptureOperation(test.title, "hyundai-${test.name}")
    class Marked(val condition: String) : CaptureOperation("Parked recording", "hyundai-Markers")
    // The plan is fixed here. The runner cannot add to it.
    class VehicleTest(val plan: FrozenTest, val streams: DiagnosticStreams) : CaptureOperation(plan.title, when {
        plan.drive -> "Driving"
        plan.check -> "test-Check"
        else -> "test-" + plan.mode.name
    })
    sealed class Trial(title: String, suffix: String) : CaptureOperation(title, suffix)
    data object Benchmark : Trial("Sampling benchmark", "benchmark")
    class Lab(val lab: PollingLab) : Trial("Polling tests", if (lab.includeSurvey) "combined-tests" else "polling-tests")
    class Optimize(val extended: Boolean) : Trial("Optimize polling", "optimizer")
    data object Verify : Trial("Verify polling", "verification")
    class Research(val plan: ResearchPlan) : Trial("Research benchmark", "research")

    override val diagnostic get() = this != Trip && this != Phone
    val background get() = this !is Trial && this !is Snapshot && this !is Manufacturer && this !is Marked &&
        (this as? VehicleTest)?.plan?.drive != false
    val label get() = when (this) {
        is Manufacturer -> condition
        is Marked -> condition
        is VehicleTest -> if (plan.drive) "" else title
        else -> ""
    }.filter { it.isLetterOrDigit() || it in " -_" }.take(36).replace(' ', '_')
}

internal data class DiagnosticStreams(
    val gps: Boolean = false, val accel: Boolean = false, val gyro: Boolean = false
)

internal data class CaptureOptions(
    val operation: CaptureOperation,
    val gps: Boolean, val accel: Boolean, val gyro: Boolean, val motionHz: Int,
    val compress: Boolean, val retainRaw: Boolean, val reconnectEnabled: Boolean,
    val autoEnd: Boolean, val graceMinutes: Int,
    val commands: List<String>, val advertised: Set<Int>, val scannerInfo: String,
    val initialSession: TuneSession?, val initialMemory: PollMemory, val initialCycle: DiagnosticCycle?,
    val selectedResearch: ResearchPlan, val useEon: Boolean, val compare: Boolean,
    val protocolNumber: String? = null
) {
    val phoneOnly = operation == CaptureOperation.Phone
    val drive = operation as? CaptureOperation.Drive
    val guided = drive?.guided == true
    val full = drive?.mode == CaptureOperation.DriveMode.FULL
    val vehicleTest = (operation as? CaptureOperation.VehicleTest)?.plan
    val marked = operation is CaptureOperation.Marked || vehicleTest?.mode == TestMode.Markers
    val timed = operation is CaptureOperation.Trial
    // Tests with their own end point. Stopping one early leaves a partial result.
    val endsItself get() = timed || test != null || scan != null ||
        vehicleTest != null && !marked && !operation.background
    val test = (operation as? CaptureOperation.Manufacturer)?.test
    val scan = (operation as? CaptureOperation.Snapshot)?.kind
    val lab = (operation as? CaptureOperation.Lab)?.lab
    val research = (operation as? CaptureOperation.Research)?.plan
    val verify = operation == CaptureOperation.Verify
    val optimizer = (operation as? CaptureOperation.Optimize)?.let { Optimizer(requireNotNull(initialSession), it.extended) }
    val cachedReadings = if (phoneOnly || operation.diagnostic) emptyList() else initialMemory.snapshots.values.toList()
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

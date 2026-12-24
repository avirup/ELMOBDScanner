package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.TestMode
import java.io.IOException

// The suffix of every recorded drive, whether ordinary, guided or with blocks.
internal const val DRIVE_SUFFIX = "Driving"

// Titles and file suffixes are only for display and file names, never dispatch keys.
internal sealed class CaptureOperation(override val title: String, val suffix: String = DRIVE_SUFFIX) : OperationRequest {
    data object Trip : CaptureOperation("Live data")
    data object Phone : CaptureOperation("Phone recording")
    class Drive(val streams: DiagnosticStreams) : CaptureOperation("Diagnostic drive")
    enum class Scan(val label: String, val fileTag: String) {
        QUICK("Fault scan", "faults"), BEFORE("Before drive", "before"), AFTER("After drive", "after")
    }
    class Snapshot(val kind: Scan, val candidates: Boolean) : CaptureOperation(kind.label, kind.fileTag)
    class Surveyed(val survey: Survey) : CaptureOperation(survey.title, "survey-${survey.name}")
    // The plan is fixed here. The runner cannot add to it.
    class VehicleTest(val plan: FrozenTest, val streams: DiagnosticStreams) : CaptureOperation(plan.title, when {
        plan.drive -> DRIVE_SUFFIX
        plan.check -> "test-Check"
        else -> "test-" + plan.mode.name
    })
    sealed class Trial(title: String, suffix: String) : CaptureOperation(title, suffix)
    data object Benchmark : Trial("Sampling benchmark", "benchmark")
    class Lab(val lab: PollingLab) : Trial("Polling tests", "polling-tests")
    class Optimize(val extended: Boolean) : Trial("Optimize polling", "optimizer")
    data object Verify : Trial("Verify polling", "verification")

    override val diagnostic get() = this != Trip && this != Phone
    val background get() = this !is Trial && this !is Snapshot && this !is Surveyed &&
        (this as? VehicleTest)?.plan?.drive != false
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
    val protocolNumber: String? = null
) {
    val phoneOnly = operation == CaptureOperation.Phone
    val guided = operation is CaptureOperation.Drive
    val vehicleTest = (operation as? CaptureOperation.VehicleTest)?.plan
    val marked = vehicleTest?.mode == TestMode.Markers
    val timed = operation is CaptureOperation.Trial
    // Tests with their own end point. Stopping one early leaves a partial result.
    val endsItself get() = timed || survey != null || scan != null ||
        vehicleTest != null && !marked && !operation.background
    val survey = (operation as? CaptureOperation.Surveyed)?.survey
    val scan = (operation as? CaptureOperation.Snapshot)?.kind
    val lab = (operation as? CaptureOperation.Lab)?.lab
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

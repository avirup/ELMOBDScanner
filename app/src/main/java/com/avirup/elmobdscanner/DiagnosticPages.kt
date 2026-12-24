package com.avirup.elmobdscanner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

// One page per task. Names are saved across recreation, so rename with care.
internal enum class DiagnosticPage(val title: String) {
    Overview("Diagnostics"),
    Vehicle("Vehicle diagnostics"), Report("Diagnostic report"),
    Capabilities("Vehicle capabilities"), RawReplies("Raw replies"),
    Research("ECU research"), Blocks("Blocks and references"), EonTests("Earlier Eon tests"), EonBlocks("Eon blocks"), Engine("Engine and emissions"),
    Modules("Other modules"), Targets("Research targets"),
    Review("Research review"), Knowledge("Vehicle knowledge"),
    Files("Vehicle files"),
    Polling("Polling optimization"), PollingTests("Polling tests"), Benchmark("Last benchmark")
}

// Back returns to the page that opened this one. Opening a page already on the
// path returns to it, so linked pages cannot build a loop.
internal class DiagnosticNavigation(path: List<DiagnosticPage> = listOf(DiagnosticPage.Overview)) {
    var path by mutableStateOf(path)
        private set
    val page get() = path.last()

    fun open(next: DiagnosticPage) {
        path = if (next in path) path.take(path.indexOf(next) + 1) else path + next
    }

    fun reset(vararg pages: DiagnosticPage) { path = listOf(DiagnosticPage.Overview) + pages }

    // False when there is nothing left inside Diagnostics to return to.
    fun back(): Boolean {
        if (path.size == 1) return false
        path = path.dropLast(1)
        return true
    }

    companion object {
        val Saver = listSaver<DiagnosticNavigation, String>({ nav -> nav.path.map { it.name } }) { names ->
            val pages = names.mapNotNull { name -> DiagnosticPage.entries.find { it.name == name } }
            DiagnosticNavigation(if (pages.firstOrNull() == DiagnosticPage.Overview) pages else listOf(DiagnosticPage.Overview))
        }
    }
}

internal enum class TestAction(val title: String) {
    FaultScan("Quick fault scan"), Before("Before drive"), GuidedDrive("Record drive"), After("After drive"),
    Rediscover("Rediscover ECU"), ResearchDrive("Record research drive"), Blocks("Benchmark selected blocks"),
    Markers("Record with markers"), Experiment("Parked experiment"),
    VehicleTest("Vehicle test"),
    Benchmark("Sampling benchmark"), PollingTests("Polling tests"), Verify("Verify polling"),
    Optimize("Optimize polling"), LongGroups("Test longer groups");

    // Timed tests share the Last benchmark result.
    val timed get() = this in setOf(Blocks, Benchmark, PollingTests, Verify, Optimize, LongGroups)
}

// Everything chosen before Start. Creating or closing one sends nothing.
internal data class TestSetup(
    val action: TestAction, val experiment: Experiment? = null, val candidates: Boolean = false,
    val condition: String = "", val streams: DiagnosticStreams = DiagnosticStreams(),
    val tests: Set<LabTest> = emptySet(), val plan: FrozenTest? = null
) {
    val title get() = plan?.title ?: experiment?.title ?: action.title
    val drive get() = action == TestAction.GuidedDrive || action == TestAction.ResearchDrive || plan?.drive == true
}

internal enum class TestEnd(val title: String) {
    Saved("Saved"), Partial("Partial result saved"), Cancelled("Cancelled · partial result saved"), Failed("Failed · nothing saved")
}

internal data class TestOutcome(val setup: TestSetup?, val title: String, val file: String?,
                                val end: TestEnd, val detail: String)

internal enum class GuidedStep(val title: String) {
    Identify("Identify"), Capabilities("Verify capabilities"), Before("Before drive"),
    Drive("Record drive"), After("After drive"), Report("Report")
}

// Saved files decide the capture steps. Identity needs a live connection each time.
internal fun guidedStep(cycle: DiagnosticCycle?, ready: Boolean) = when {
    cycle?.complete == true -> GuidedStep.Report
    !ready -> GuidedStep.Identify
    cycle == null -> GuidedStep.Before
    cycle.drive.isEmpty() -> GuidedStep.Drive
    else -> GuidedStep.After
}

internal val DiagnosticCycle.missing get() = when {
    drive.isEmpty() -> "Next · record the drive, then scan again"
    after.isEmpty() -> "Next · after-drive scan"
    else -> "Complete"
}

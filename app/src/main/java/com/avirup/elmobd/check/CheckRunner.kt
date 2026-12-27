package com.avirup.elmobd.check

import android.content.Context
import android.os.Build
import com.avirup.elmobd.BuildConfig
import com.avirup.elmobd.engine.AdapterCheck
import com.avirup.elmobd.engine.CheckReport
import com.avirup.elmobd.engine.Verdict
import com.avirup.elmobd.engine.WireEvent
import com.avirup.elmobd.scanner.BluetoothTransport
import com.avirup.elmobd.scanner.PairedAdapter
import com.avirup.elmobd.scanner.PhoneClock
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// Runs the adapter check outside the screen. Step 7 removes this file with the check screen.
class CheckRunner(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file = File(context.filesDir, "adapter-check.txt")
    private val current = MutableStateFlow<CheckReport?>(null)
    private val text = MutableStateFlow(runCatching { file.readText() }.getOrNull())
    private var job: Job? = null
    @Volatile private var ending = ""

    val report: StateFlow<CheckReport?> = current
    // The last finished report, kept until the next one.
    val saved: StateFlow<String?> = text

    fun start(adapter: PairedAdapter) {
        if (job?.isActive == true) return
        val began = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        job = scope.launch {
            val done = try {
                AdapterCheck({ BluetoothTransport(adapter) }, PhoneClock) { current.value = it }.run()
            } catch (e: CancellationException) {
                val partial = current.value?.copy(running = false, status = ending)
                current.value = partial
                partial?.let { keep(it, adapter, began) }
                throw e
            }
            keep(done, adapter, began)
        }
    }

    fun stop() = end("Stopped by you")
    // Also when the screen turns off or a call covers it.
    fun leave() = end("Stopped because the app was no longer on screen")

    private fun end(why: String) {
        // Only the first reason counts.
        if (job?.isActive != true) return
        ending = why
        job?.cancel()
    }

    private fun keep(report: CheckReport, adapter: PairedAdapter, began: Instant) {
        val written = render(report, adapter.name, began)
        text.value = written
        runCatching { file.writeText(written) }
    }
}

// The Bluetooth address is left out, because the report is meant to be shared.
private fun render(report: CheckReport, adapter: String?, began: Instant) = buildString {
    appendLine("Adapter check · $began")
    appendLine("App ${BuildConfig.VERSION_NAME} build ${BuildConfig.VERSION_CODE} · ${BuildConfig.COMMIT}")
    appendLine("Phone ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
    appendLine("Adapter ${adapter ?: "without a name"}")
    appendLine(report.status)
    appendLine()
    for (f in report.findings) appendLine("[${f.verdict.label}] ${f.question} · ${f.detail}")
    appendLine()
    appendLine("Raw log · milliseconds since the start")
    for (e in report.log) appendLine(e.line())
}

internal val Verdict.label get() = when (this) {
    Verdict.Yes -> "Yes"
    Verdict.No -> "No"
    Verdict.Unclear -> "Unclear"
    Verdict.NotTested -> "Not tested"
}

// Control characters stay visible, so a saved report can become a test case.
internal fun WireEvent.line(): String {
    val sign = when (kind) {
        WireEvent.Kind.Sent -> "→"
        WireEvent.Kind.Received -> "←"
        WireEvent.Kind.Interrupt -> "‖"
        WireEvent.Kind.Stray -> "?"
        WireEvent.Kind.Note -> "·"
    }
    val shown = text.map { c -> when {
        c == '\r' -> "\\r"
        c == '\n' -> "\\n"
        kind != WireEvent.Kind.Note && c !in ' '..'~' -> "\\x%02X".format(c.code)
        else -> c.toString()
    } }.joinToString("")
    return "%7d %s %s".format(at.inWholeMilliseconds, sign, shown)
}

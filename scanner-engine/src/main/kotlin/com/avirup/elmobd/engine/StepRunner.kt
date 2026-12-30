package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.StepKind

// One step as it happened, on the clock of the replies. The driver had done it at "confirmedMs".
data class StepRecord(val step: Int, val round: Int, val state: String, val startMs: Long, val confirmedMs: Long, val endMs: Long, val typed: Double? = null)

enum class StepPhase { Asking, Measuring, Paused, Done }

// What the screen shows. "left" counts down while measuring, and is null when the end depends on the car.
data class StepView(val planned: PlannedStep?, val phase: StepPhase, val number: Int, val total: Int, val left: Long? = null, val problem: String? = null)

// Goes through the steps of one run. It knows only times and values, so a test can play the driver.
internal class StepRunner(private val run: PlannedRun) {
    private val done = mutableListOf<StepRecord>()
    private var index = 0
    private var started: Long? = null
    private var confirmed: Long? = null
    private var typed: Double? = null
    private var paused: String? = null
    private val answers = mutableMapOf<Block, Int>()
    private val seen = mutableSetOf<Int>()

    val records: List<StepRecord> get() = done
    val over get() = index >= run.steps.size
    val begun get() = done.isNotEmpty() || confirmed != null
    private val now get() = run.steps[index]
    private val byDriver get() = now.what.kind in setOf(StepKind.Switch, StepKind.Select, StepKind.Change, StepKind.Enter)

    fun view(at: Long): StepView {
        if (over) return StepView(null, StepPhase.Done, run.steps.size, run.steps.size)
        val phase = if (paused != null) StepPhase.Paused else if (confirmed == null) StepPhase.Asking else StepPhase.Measuring
        val left = confirmed?.takeIf { phase == StepPhase.Measuring && now.what.reading.let { byDriver || it == null || now.what.kind == StepKind.Hold } }
            ?.let { (it + length() - at).coerceAtLeast(0) }
        return StepView(now, phase, index + 1, run.steps.size, left, paused)
    }

    // The driver tapped, or typed a value.
    fun confirm(at: Long, value: Double? = null): Boolean {
        if (over || paused != null || confirmed != null || !byDriver) return false
        if (now.what.kind == StepKind.Enter && value == null) return false
        typed = value
        measure(at)
        return true
    }

    private fun measure(at: Long) {
        confirmed = at
        answers.clear()
    }

    // Replies sent while the ECU and the driver were still busy do not count.
    fun heard(sent: Long, blocks: Collection<Block>) {
        val from = confirmed ?: return
        if (sent >= from + TestLimits.SETTLE_MS) for (block in blocks) if (block in run.blocks) answers[block] = (answers[block] ?: 0) + 1
    }

    // A lost condition or connection starts the step again. What was measured of it is never judged.
    fun tick(at: Long, values: Map<String, Double>, problem: String?) {
        if (over) return
        if (started == null) started = at
        if (problem != null) {
            paused = problem
            confirmed = null
            typed = null
            return
        }
        paused = null
        val from = confirmed
        when (now.what.kind) {
            StepKind.Hold -> hold(at, values)
            StepKind.Drive -> {
                if (from == null) measure(at)
                values[ROAD_SPEED]?.let { speed -> now.what.speeds.filter { kotlin.math.abs(speed - it) <= 7 }.forEach { seen += it } }
                val covered = now.what.speeds.all { it in seen }
                if (from != null && at - from >= length() && (covered || at - from >= length() * 2)) next(at)
            }
            StepKind.Wait -> {
                if (from == null) measure(at)
                val value = now.what.reading?.let { values[it] }
                val reached = if (now.what.reading == null) from != null && at - from >= length()
                    else value != null && (now.what.min == null || value >= now.what.min!!) && (now.what.max == null || value <= now.what.max!!)
                if (reached) next(at)
            }
            else -> if (from != null && at - from >= length() && (answered() || at - from >= TestLimits.LONGEST_STEP_MS)) next(at)
        }
    }

    private fun hold(at: Long, values: Map<String, Double>) {
        val value = values[now.what.reading]
        if (value == null || value < now.what.min!! || value > now.what.max!!) {
            confirmed = null
            return
        }
        val from = confirmed
        if (from == null) measure(at) else if (at - from >= length()) next(at)
    }

    private fun answered() = run.blocks.all { (answers[it] ?: 0) >= TestLimits.REPLIES }

    private fun length(): Long = when (now.what.kind) {
        StepKind.Drive -> (now.what.seconds ?: TestLimits.DRIVE_SECONDS) * 1000L
        StepKind.Wait -> (now.what.seconds ?: 0) * 1000L
        StepKind.Hold -> maxOf((now.what.seconds ?: 0) * 1000L, run.stepMs).coerceAtMost(TestLimits.LONGEST_STEP_MS)
        else -> run.stepMs + now.pauseMs
    }

    private fun next(at: Long) {
        done += StepRecord(now.step, now.round, now.state, started ?: at, checkNotNull(confirmed), at, typed)
        index++
        started = at
        confirmed = null
        typed = null
        seen.clear()
    }
}

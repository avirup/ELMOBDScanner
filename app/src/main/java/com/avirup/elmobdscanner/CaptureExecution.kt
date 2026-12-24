package com.avirup.elmobdscanner

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

// Worker-side dispatch. No UI state or Bluetooth socket access.
internal class CaptureExecution(
    val session: RecordingSession,
    private val feedback: CaptureFeedback,
    private val fuel: FuelEngine?,
    val batch: Observations,
    private val store: CapabilityStore,
    private val recover: (AtomicBoolean) -> Acquisition?,
    private val demand: () -> Set<String>
) {
    private val config = session.options
    private val pending = ArrayList<Attempt>(256)
    private var offset = 0L
    private fun flushAttempts() {
        if (pending.isEmpty()) return
        try {
            session.sessionStore.appendAttempts(session.name,offset,pending)
            offset += pending.size
        } catch (_: android.database.SQLException) {
            batch.record = null
            feedback.storageError()
        } finally { pending.clear() }
    }

    private val capture = if (config.full) FullCapture(feedback.progress) else null
    val runner = config.vehicleTest?.let(::VehicleTestRunner)
    private val baseline = "previous-${config.test?.name}"
    private var pipeline: CapturePipeline? = null
    private var description = ""
    var result = ""
    var scanComplete = false
    var additional = if (config.guided) config.initialCycle?.additional.orEmpty() else emptyMap()
    var files = emptyList<String>()
    val driveComplete get() = config.guided && !session.partial && pipeline?.receivedDriveData == true

    private fun prepare(initial: Acquisition?): Pair<SessionCsv, CapturePipeline> = with(session) {
        with(config) {
            open()
            val pair = initialSession?.pair
            val knowledge = if (BuildConfig.DIAGNOSTICS && pair != null && operation.diagnostic && runner == null)
                runCatching { sessionStore.resolveKnowledge(pair) }
                    .onFailure { feedback.storageError() }.getOrNull() else null
            val vehicle = initialSession?.pair?.vehicleId
            val approved = if (operation.background && compare && knowledge != null && vehicle != null) runCatching {
                ApprovedSources(knowledge.fields.filter { it.reference != null && sessionStore.review(vehicle,it).approved })
            }.onFailure { feedback.storageError() }.getOrNull() else null
            description = buildList {
                knowledge?.let { add(it.tag) }
                if (!phoneOnly) add(if (retainRaw) "Vehicle + raw" else "Vehicle")
                if (gps) add("GPS")
                if (accel) add("Accelerometer $motionHz Hz")
                if (gyro) add("Gyroscope $motionHz Hz")
                if (full) add("Full Hyundai · " + eonSweep.joinToString())
                else if (compare || research!=null) add("Research " + selectedResearch.blocks.joinToString() + " · refs " + selectedResearch.references.joinToString().ifEmpty { "automatic" })
                vehicleTest?.let { add(it.file.tag + " · " + it.mode.label + " · " + it.levelText) }
                if (drive != null) {
                    add(if (guided) "Diagnostic drive" else "Research drive")
                    add("Standard requests " + commands.joinToString())
                    if (additional.isNotEmpty()) add("Verified extras " + additional.keys.joinToString())
                }
            }.joinToString(" · ")
            runCatching {
                recordings.awaitIndexRecovery()
                val packages = buildList {
                    if (!phoneOnly) add(Definitions.generic)
                    if (useEon || test != null) add(Definitions.eon)
                    knowledge?.let { add(it.catalogue) }
                }
                val origin = when (operation) {
                    is CaptureOperation.Optimize -> "optimizer"
                    CaptureOperation.Trip -> "ordinary"
                    CaptureOperation.Phone -> "phone"
                    else -> "diagnostic"
                }
                val configuration = listOf("v1",initialSession?.tune?.encode() ?: "default",
                    compress,description).joinToString("|")
                val plan = vehicleTest?.encode() ?: listOf(commands.joinToString(","),selectedResearch.blocks.joinToString(","),
                    selectedResearch.references.joinToString(","),additional.toSortedMap(),
                    (operation as? CaptureOperation.Optimize)?.extended,
                    scan,operation.label).joinToString("|")
                sessionStore.begin(name,clock.origin,pair ?: vehicleTest?.identity,description,packages,fuel?.config,origin,
                    operation.title,configuration,plan)
                if (BuildConfig.DIAGNOSTICS) batch.record = {
                    pending.add(it)
                    if (pending.size >= 256) flushAttempts()
                }
            }.onFailure { feedback.storageError() }
            val main = output.open(phoneOnly, description, if (operation.background) cachedReadings else emptyList(), fuel)
            val comparison = if (research != null || compare && retainRaw ||
                test in setOf(Experiment.All, Experiment.Compare, Experiment.Engine, Experiment.Legacy, Experiment.Cluster))
                output.comparison() else null
            val run = test?.let {
                val old = history.getStringSet(baseline, emptySet()).orEmpty()
                ExperimentalRun(it, old.associate { entry -> entry.substringBefore('=') to entry.substringAfter('=') })
            }
            if (runner != null && !runner.plan.check) runner.log = output.blockLog()
            startSensors(feedback.sensors)
            main to CapturePipeline(session, feedback, main, knowledge, approved, batch, fuel, additional, comparison, run, runner, initial)
        }
    }

    fun execute(initial: Acquisition?) = with(session) {
        try {
            val (writer, pipe) = prepare(initial)
            pipeline = pipe
            if (!stop.get()) {
                if (config.operation.diagnostic) initial?.configure(false)
                if (!stop.get()) dispatch(writer, pipe)
            }
        } catch (e: Exception) {
            partial = true
            endReason = "Recording interrupted · ${e.message ?: "unknown error"}"
        } finally {
            if (!partial && stop.get() && config.endsItself) {
                partial = true
                endReason = "Test cancelled · partial evidence saved"
            }
            val end = clock.utc(SystemClock.elapsedRealtime())
            val pipe = pipeline
            finalizeCapture({ (pipe?.acquisition ?: initial)?.lease?.release() }) {
                if (pipe != null) saveReports(pipe)
            }
            if (capture != null) endReason += " · " + capture.summary().lineSequence().first()
            if (gaps > 0) endReason += " · $gaps scanner gaps"
            val key = config.initialSession?.pair?.key
            flushAttempts()
            if (config.operation == CaptureOperation.Trip && key != null && batch.changed.isNotEmpty() && !partial)
                runCatching { store.save(key,batch) }.onFailure { feedback.storageError() }
            files = recordings.listFiles()
            // Promote only after settings restoration and all writer/report closes succeeded.
            val experiment = pipe?.run
            if (!partial && !stop.get() && name in files && experiment?.finished == true && experiment.current.isNotEmpty()) {
                val values = experiment.current.map { "${it.key}=${it.value}" }.toSet()
                history.edit().putStringSet(baseline, values).putString("$baseline-file", name).apply()
            }
            if (name in files) runCatching {
                sessionStore.finish(name, end, endReason, gaps, fuel)
                config.initialCycle?.let { cycle ->
                    if (driveComplete) sessionStore.link(cycle.copy(drive = name))
                    if (config.scan == CaptureOperation.Scan.AFTER && scanComplete && !partial && !cycle.complete)
                        sessionStore.link(cycle.copy(after = name))
                }
            }.onFailure { feedback.storageError() }
            publishOutcome(files, pipe?.misses ?: 0, pipe?.attempts ?: 0)
        }
    }

    private fun saveReports(pipe: CapturePipeline) = with(session) {
        if (pipe.stats.isNotEmpty()) runCatching { sessionStore.saveStats(name,pipe.stats) }
            .onFailure { feedback.storageError() }
        pipe.performance?.let { output.report(description + "\n" + it.report() + capture?.summary().orEmpty()) }
        if (result.isNotEmpty()) output.report(result)
        pipe.share?.let { output.report(it.toString(), ".csv") }
        pipe.counts?.let {
            output.report(it.csv(false), "-commands.csv")
            if (pipe.share != null) output.report(it.csv(true), "-filtered-commands.csv")
        }
    }

    private fun dispatch(writer: SessionCsv, pipe: CapturePipeline) = with(session) {
        with(config) {
            val request = pipe::request
            val file = output.file
            val checkpoint: (String) -> Unit = { output.report(it) }
            when (val op = operation) {
                CaptureOperation.Phone -> {
                    feedback.status("Recording phone sensors")
                    events?.mark("Phone recording started")
                    while (!stop.get()) {
                        if (recorder?.available != true) {
                            partial = true
                            endReason = "Recording stopped · phone sensors unavailable"
                            break
                        }
                        events?.drain(output.eventCsv)
                        val size = output.size
                        feedback.size(size, "")
                        if (output.lowSpace) {
                            partial = true
                            endReason = "Stopped · low storage"
                            break
                        }
                        Thread.sleep(500)
                    }
                    events?.mark("Phone recording stopped")
                    val end = SystemClock.elapsedRealtime()
                    Transaction("SESSION",end,end,"",listOf(
                        Reading("Outcome","Phone",endReason,"","status")
                    ),clock.utc(end)).appendTo(writer,"stop")
                }
                is CaptureOperation.Marked -> {
                    result = file.name + "\n" + parkedCapture(stop::get) {
                        request(it, "parked", Long.MAX_VALUE)
                    }
                }
                is CaptureOperation.Manufacturer -> {
                    val run = requireNotNull(pipe.run)
                    result = file.name + "\n" + run.capture(stop::get) { command ->
                        request(command, run.stage, Long.MAX_VALUE)
                    }
                    val prior = history.getString("$baseline-file", null)
                    if (prior != null) result += "\nComparison baseline · $prior"
                }
                is CaptureOperation.VehicleTest -> {
                    val runner = requireNotNull(runner)
                    try {
                        runner.run(stop::get, SystemClock::elapsedRealtime, feedback.status, pipe::requestTest)
                    } catch (e: java.io.IOException) {
                        runner.interrupted((if (op.plan.drive) "Drive interrupted · " else "Test interrupted · ") + e.message)
                    }
                    if (runner.broken) partial = true
                    // Low storage has already given its own reason.
                    if (!partial || runner.broken) endReason = runner.headline
                    result = file.name + "\n" + runner.report()
                }
                is CaptureOperation.Snapshot -> {
                    val scan = parkedReport(op.kind == CaptureOperation.Scan.BEFORE, advertised, op.candidates, stop::get) {
                        request(it, op.suffix, Long.MAX_VALUE)
                    }
                    scanComplete = scan.complete
                    if (!scan.complete) {
                        partial = true
                        endReason = "Incomplete scan · " + scan.text.lineSequence().first()
                    }
                    additional = scan.additional
                    result = buildString {
                        appendLine(file.name)
                        appendLine(scannerInfo)
                        if (op.kind == CaptureOperation.Scan.AFTER && scan.complete && initialCycle != null &&
                            initialCycle.drive.isNotEmpty() && !initialCycle.complete) {
                            appendLine("Baseline · " + initialCycle.before)
                            appendLine("Drive · " + initialCycle.drive)
                            appendLine(compareScans(recordings.readReport(initialCycle.before, false), scan.text))
                        }
                        append(scan.text)
                    }
                }
                is CaptureOperation.Research -> result = researchTrial(op.plan, initialSession!!.pair,
                    commands, stop::get, feedback.status, checkpoint, skip = { cmd, reason ->
                        batch.record?.invoke(Attempt(reason,cmd,null,clock.utc(SystemClock.elapsedRealtime()).toEpochMilli(),
                            0,Reply.SKIPPED.name))
                    }) { cmd, stage -> request(cmd, stage, Long.MAX_VALUE) }
                CaptureOperation.Verify -> {
                    feedback.status("Checking polling for 30 seconds")
                    result = verifyPolling(commands, initialSession!!, stop::get, SystemClock::elapsedRealtime) {
                        request(it, "verify", Long.MAX_VALUE)
                    }
                }
                is CaptureOperation.Optimize -> result = requireNotNull(optimizer).run(commands, stop::get,
                    feedback.status, checkpoint) { cmd, stage -> request(cmd, stage, Long.MAX_VALUE) }
                is CaptureOperation.Lab -> {
                    op.lab.saveBenchmark = checkpoint
                    result = op.lab.run(commands, stop::get, feedback.status, SystemClock::elapsedRealtime, request)
                }
                CaptureOperation.Benchmark -> result = if (!request("010D", "parked", Long.MAX_VALUE).stationary())
                    "Stopped · speed unavailable or vehicle moving"
                else benchmark(commands, stop::get, feedback.status, request)
                CaptureOperation.Trip -> ordinaryDrive(pipe)
                is CaptureOperation.Drive -> {
                    try {
                        runDiagnosticDrive(commands, initialSession?.pair, compare, selectedResearch,
                            additional.keys, capture, stop::get, feedback.status, SystemClock::elapsedRealtime
                        ) { cmd, stage -> pipe.request(cmd, stage, Long.MAX_VALUE) }
                    } catch (_: TransportLost) {
                        pipe.gap()
                        gaps++
                        partial = true
                        endReason = "Diagnostic drive interrupted · partial recording saved"
                        events?.mark("Scanner gap")
                    }
                }
            }
        }
    }

    private fun ordinaryDrive(pipe: CapturePipeline) = with(session) {
        while (!stop.get()) {
            val transport = requireNotNull(pipe.acquisition)
            try {
                recordTrip(transport, stop::get, SystemClock::elapsedRealtime, demand) { cmd, stage ->
                    pipe.request(cmd, stage, Long.MAX_VALUE)
                }
                break
            } catch (_: TransportLost) {
                pipe.gap()
                if (stop.get()) break
                gaps++
                events?.mark("Scanner gap")
                events?.drain(output.eventCsv)
                val original = config.initialSession?.pair
                val next = if (!config.reconnectEnabled || ++pipe.consecutiveGaps > 3 ||
                    original?.key == null) null else {
                    transition(SessionState.RECOVERING)
                    recover(stop)
                }
                if (next == null || !sameRecordingSource(original, next.session?.pair)) {
                    partial = true
                    endReason = when {
                        !config.reconnectEnabled -> "Partial recording saved · reconnect disabled"
                        original?.key == null -> "Partial recording saved · unverified vehicle identity"
                        next == null -> "Partial recording saved · scanner unavailable"
                        else -> "Drive interrupted · vehicle and scanner could not be verified"
                    }
                    next?.lease?.release()
                    break
                }
                next.memory.rejected.addAll(transport.memory.rejected)
                pipe.acquisition = next
                transition(SessionState.RUNNING)
                events?.mark("Scanner reconnected")
                feedback.status("Recording resumed")
            }
        }
    }
}

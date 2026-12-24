package com.avirup.elmobdscanner

import android.os.SystemClock
import java.io.IOException

internal class CaptureFeedback(
    val status: (String) -> Unit,
    val count: () -> Unit,
    val size: (Long, String) -> Unit,
    val sample: (Transaction, List<Transaction>) -> Unit,
    val sensors: (String) -> Unit,
    val progress: (CaptureProgress) -> Unit,
    val gap: () -> Unit,
    val storageError: () -> Unit
)

// One per operation. The operation chooses the command and deadline. This pipeline
// processes the reply and hands the same decoded samples to storage and its owner.
internal class CapturePipeline(
    private val session: RecordingSession,
    private val feedback: CaptureFeedback,
    private val writer: SessionCsv,
    private val knowledge: VehicleKnowledge?,
    private val approved: ApprovedSources?,
    private val batch: Observations,
    private val fuel: FuelEngine?,
    private val additional: Map<String, String>,
    private val comparison: ComparisonLog?,
    val run: ExperimentalRun?, private val runner: VehicleTestRunner?,
    initial: Acquisition?
) {
    private val config = session.options
    private val phone = config.operation.background
    private val parked = !phone && !config.timed
    private val stream = DerivedStream()
    private val guard = TripGuard(config.autoEnd && !config.operation.diagnostic,
        config.graceMinutes * 60_000L, "010D" in config.commands)
    private val monitor = session.events?.let { log -> DriveMonitor { ms, label -> log.mark(label, ms) } }
    private val vehicle = config.initialSession?.pair?.vehicleId
    private val liveDecoder = if (config.compare || config.research != null) ExperimentalRun(Experiment.Engine, emptyMap()) else null
    val performance = if (phone && !config.phoneOnly) AcquisitionStats(criticalPids.filter { it in config.commands }) else null
    val counts = if (config.research != null || config.compare || config.test != null) CommandSummary() else null
    val share = if (config.test == Experiment.All || runner?.plan?.private == true) java.io.StringWriter().apply { write(Transaction.HEADER) } else null
    val stats = mutableMapOf<String,FieldStats>()
    private val referenceTimes = mutableMapOf<String,Long>()
    private var sizeCheckedAt = 0L
    private var validPids = 0
    private var consecutiveMisses = 0
    var attempts = 0
    var misses = 0
    var consecutiveGaps = 0
    var receivedDriveData = false
    var acquisition = initial

    fun gap() {
        referenceTimes.clear()
        consecutiveMisses = 0
        approved?.gap()
        guard.gap()
        stream.gap()
        comparison?.gap()
        monitor?.gap()
        fuel?.gap()
        feedback.gap()
    }

    // One request of a test from a vehicle file. The runner owns the order, the meaning of the
    // reply and every safety decision. This only stores the exchange and shows it.
    fun requestTest(wire: String, stage: String): Transaction = with(session) {
        val runner = requireNotNull(runner)
        val attempted = SystemClock.elapsedRealtime()
        var failure = "Timeout"
        val response = try {
            requireNotNull(acquisition).lease.exchange(wire, 10_000)
        } catch (e: IOException) {
            if (e.message?.contains("timed out") != true) failure = "Disconnected"
            null
        }
        val end = response?.receivedMs ?: SystemClock.elapsedRealtime()
        val tx = Transaction(wire, response?.sentMs ?: attempted, end, response?.raw?.let { "$it>" }.orEmpty(),
            if (response != null) runner.decode(wire, response.raw)
            else listOf(Reading(wire, "Unknown", "", "", if (stop.get()) "Interrupted" else failure)), clock.utc(end))
        runner.attempt(stage, tx)?.let { batch.record?.invoke(it) }
        val block = runner.blockRequest
        val parts = if (!block && tx.received) tx.logical() else listOf(tx)
        for (part in parts) part.appendTo(writer, if (part.command == wire) stage else "$stage-$wire", flush = false)
        if (share != null && !runner.privateRequest) tx.appendTo(share, stage)
        for (part in parts) if (!block) {
            if (phone && stage == "live") stream.process(part, true).forEach { it.appendTo(writer, "calculated-v1", flush = false) }
            if (phone) part.samples.forEach { monitor?.accept(end, part.command, it.source, it.quality, it.value) }
        }
        writer.flush()
        events?.drain(output.eventCsv)
        attempts++
        if (response == null || !block && !wire.startsWith("AT") && !tx.received) misses++
        if (end - sizeCheckedAt >= 1000L) {
            sizeCheckedAt = end
            if (output.lowSpace) {
                partial = true
                endReason = "Stopped · low storage"
                stop.set(true)
            }
            feedback.size(output.size, "")
        }
        feedback.count()
        // Private replies stay in the recording and never reach the screen.
        feedback.sample(if (!runner.privateRequest) tx else tx.copy(raw = "", samples = listOf(
            Reading(wire, tx.samples.first().source, "", "", "Private · saved in the recording"))), emptyList())
        if (response == null) throw IOException(if (stop.get()) "Link interrupted" else "$wire · $failure")
        tx
    }

    fun request(wire: String, stage: String, deadlineMs: Long): Transaction {
        val transport = requireNotNull(acquisition)
        with(session) { with(config) {
            val fast = phone && transport.session!=null
            if (operation == CaptureOperation.Trip || verify) try {
                transport.configure(fast || verify)
            } catch (_: IOException) {
                if (verify) throw IOException("Adapter timing rejected. Reconnect.")
                throw TransportLost()
            }
            if (parked) feedback.status("${run?.stage ?: operation.title} · $wire")
            val attempted = SystemClock.elapsedRealtime()
            var failure = "Timeout"
            val response = try {
                transport.lease.exchange(wire, 10_000)
            } catch (e: IOException) {
                if (operation.diagnostic && e.message?.contains("timed out") != true) failure = "Disconnected"
                null
            }
            val start = response?.sentMs ?: attempted
            val raw = response?.raw
            val end = response?.receivedMs ?: SystemClock.elapsedRealtime()
            val fields = if ((verify || research!=null) && raw!=null && wire.startsWith("01"))
                decodeCan(wire,raw,initialSession!!.pair.ecu,true)
            else if (raw!=null && optimizer!=null) labDecode(wire,raw,initialSession!!.pair.ecu)
            else if (raw != null && stage == "diagnostic-live") {
                if (labMessage(raw)?.first == additional[wire]) surveyReading(wire, raw)
                else listOf(Reading(wire, "Unknown", "", "", "Missing or unexpected ECU reply"))
            }
            else if (raw!=null && fast && wire.startsWith("01")) decodeCan(wire,raw,transport.session!!.pair.ecu,true)
            else if (raw != null && research!=null && wire !in driveBlocks) diagnosticReadings(wire,raw)
            else if (raw != null && lab != null) lab.decode(wire,raw)
            else if (raw != null && run != null) run.decode(wire, raw)
            else if (raw != null && marked) liveDecoder!!.decode(wire, raw)
            else if (raw != null && parked && (wire.startsWith("01") || wire == "ATRV"))
                surveyReading(wire, raw)
            else if (raw != null && liveDecoder != null && (stage == "setup" || wire in driveBlocks))
                liveDecoder.decode(wire, raw)
            else if (raw != null && parked) diagnosticReadings(wire, raw, protocolNumber)
            else if (raw != null) readings(wire, raw) else listOf(
                Reading(if (run != null || lab != null || optimizer!=null) wire else names[wire.drop(2).toIntOrNull(16)] ?: "Adapter voltage",
                    "Unknown", "", "", if (stop.get()) "Interrupted" else failure)
            )
            val exchange = Transaction(wire, start, end,
                if (raw == null) "" else "$raw>", fields, clock.utc(end))
            val outcome = if (BuildConfig.DIAGNOSTICS &&
                (operation.diagnostic || stage != "setup" || wire.startsWith("ATSH")))
                batch.observe(exchange,stage,operation.diagnostic) else null
            val original = if (outcome != null && outcome in rejectedReplies &&
                !(scan != null && fields.attributed()) && fields.any { it.value.isNotEmpty() } &&
                (wire.startsWith("01") || wire.startsWith("21") || wire.startsWith("22")))
                exchange.copy(samples=listOf(Reading(wire,"Unknown","","",outcome.name)))
            else exchange
            if (stage!="setup" && stage!="restore") performance?.add(original)
            if (compare && stage=="live") {
                for (id in members(wire)) if (original.received) referenceTimes[id]=end else referenceTimes.remove(id)
            } else if (stage=="hyundai-live" && original.usableBlock()) {
                selectedResearch.refs(wire,commands).mapNotNull(referenceTimes::get).maxOrNull()?.let { performance?.reference(end-it) }
            }
            // A malformed group belongs to the wire request only. It is
            // not a missing RPM sample or a failure of every member.
            if (fast && stage=="live" && members(wire).size > 1 && !original.received) {
                stream.gap()
                fuel?.gap()
                (if (retainRaw) original else original.copy(raw="")).appendTo(writer,"group-failed")
                attempts++
                misses++
                feedback.count()
                if (raw == null) {
                    if (!operation.diagnostic && !compare && !stop.get()) transport.session?.failed(wire)
                    throw TransportLost()
                }
                return original
            }
            // Save all logical members of one prompt together before processing
            // side effects such as guard decisions or comparison reports.
            val decoded = if (fast || research!=null && original.received) original.logical().sortedBy { when(it.command) {
                "015E" -> 3
                "010C" -> 2
                "010B" -> 1
                else -> 0
            } } else listOf(original)
            for (part in decoded) {
                val persisted = if (retainRaw) part else part.copy(raw = "")
                val label = if (end > deadlineMs) "$stage-late" else if (wire!=part.command) "$stage-$wire" else stage
                persisted.appendTo(writer,label,flush=false)
            }
            val extra = knowledge?.decode(original,retainRaw)
            if (knowledge != null && extra != null)
                extra.appendTo(writer,knowledge.tag,flush=false)
            writer.flush()
            extra?.samples?.forEach { sample ->
                if (sample.signal != "Payload") stats.getOrPut(sample.signal) { FieldStats() }.accept(sample)
            }
            if (stage=="live" && approved!=null) decoded.forEach(approved::observe)
            if (extra!=null && approved!=null && stage=="hyundai-live" && vehicle!=null) {
                approved.alternatives(extra) { field ->
                    runCatching { sessionStore.decide(vehicle,field,Decision.Suspended) }
                        .onFailure { feedback.storageError() }
                }
            }
            for ((index,transaction) in decoded.withIndex()) {
                val command=transaction.command
                val samples=transaction.samples
                val derived = if (phone && stage == "live") stream.process(transaction,true) else emptyList()
                derived.forEach { it.appendTo(writer,"calculated-v1") }
                if (fuel != null && stage != "setup" && stage != "diagnostic-live") {
                    for (s in samples) {
                        val model = fuel.accept(end,command,s.source,s.signal,s.value,s.quality,command=="010B" && decoded.any { it.command=="010C" }) ?: continue
                        transaction.copy(command="FUEL", raw="", samples=fuel.result(model).readings(model))
                            .appendTo(writer,"fuel-v1")
                    }
                }
                if (phone && stage == "live" && command.startsWith("01") && transaction.received)
                    validPids++
                if (phone && index==0 && (stage == "live" || stage == "diagnostic-live") && command.startsWith("01")) {
                    attempts++
                    if (!transaction.received) misses++ else if (stage == "live") receivedDriveData = true
                    if (stage == "live") {
                        consecutiveMisses = if (transaction.received) 0 else consecutiveMisses + 1
                        if (transaction.received && "010C" !in transport.commands) consecutiveGaps = 0
                    }
                }
                if (monitor != null && stage != "setup" && stage != "diagnostic-live") {
                    for (sample in samples)
                        monitor.accept(end, command, sample.source, sample.quality, sample.value)
                }
                events?.drain(output.eventCsv)
                if (end - sizeCheckedAt >= 1000L) {
                    sizeCheckedAt = end
                    val size = output.size
                    if (output.lowSpace) {
                        partial = true
                        endReason = "Stopped · low storage"
                        stop.set(true)
                    }
                    val elapsed = (end - clock.startMs).coerceAtLeast(1L)
                    val summary = "%.1f PID/s · %d/%d missing · %d gaps".format(
                        validPids * 1000.0 / elapsed, misses, attempts, gaps)
                    feedback.size(size, if (phone) summary else "")
                }
                comparison?.add(transaction,stage)
                counts?.add(transaction,stage)
                if (share != null && command !in privateCommands) transaction.appendTo(share, stage)
                if (index == 0) feedback.count()
                if (operation.diagnostic || stage == "live") feedback.sample(transaction, derived)
                if (phone && raw == null) {
                    if (!operation.diagnostic && fast && !compare && !stop.get() && stage != "diagnostic-live") transport.session?.failed(wire)
                    throw TransportLost()
                }
                if (phone && command == "010D" && stage == "live")
                    guard.speed(end, samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull())
                if (phone && command == "010C" && stage == "live") {
                    val rpm = samples.firstOrNull { it.quality == "valid" }?.value?.toDoubleOrNull()
                    if (rpm != null) consecutiveGaps = 0
                    when (guard.rpm(end, rpm)) {
                        TripGuard.Decision.RETRY -> throw TransportLost()
                        TripGuard.Decision.WAIT -> {
                            feedback.status("Engine stopped · waiting up to $graceMinutes min")
                        }
                        TripGuard.Decision.RESUMED -> {
                            feedback.status("Recording · engine restarted")
                        }
                        TripGuard.Decision.FINISH -> {
                            endReason = "Recording saved · engine off for $graceMinutes min"
                            autoStopped = true
                            events?.mark("Automatic stop")
                            stop.set(true)
                        }
                        else -> Unit
                    }
                }
            }
            if (phone && consecutiveMisses >= 8) throw TransportLost()
            // Preserve the triggering reply before aborting. Snapshots produce their
            // own incomplete report and require a consistent speed responder.
            if (!phone && scan == null && raw != null) {
                if (wire.withoutCount() == "010D") {
                    val speed = readings("010D", raw).singleOrNull()
                    if (speed?.quality != "valid" || speed.value.toDoubleOrNull() != 0.0)
                        throw IOException("Parked test stopped · moving or speed unavailable")
                } else if ("010D" in members(wire) && fields.any {
                        it.signal == names[13] && it.quality == "valid" && it.value.toDoubleOrNull() != 0.0
                    }) throw IOException("Parked test stopped · vehicle moving")
            }
            if (raw == null) throw IOException(if (stop.get()) "Link interrupted" else "$wire · $failure")
            return original
        } }
    }
}

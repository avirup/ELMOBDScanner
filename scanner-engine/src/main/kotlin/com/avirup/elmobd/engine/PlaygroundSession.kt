package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.vehicles.BlockSearch
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PlaygroundPhase(val label: String) {
    Idle("Not running"), Watching("Watching"), Scanning("Looking for blocks"), Starting("Starting recording"), Recording("Recording blocks"),
    Waiting("Waiting for the car"), Saving("Saving recording")
}

// "running" means that the Playground has the car. "remaining" counts down while the car is gone.
data class PlaygroundState(val phase: PlaygroundPhase = PlaygroundPhase.Idle, val opened: Boolean = false, val ready: Boolean = false,
                           val blocks: List<Block> = emptyList(), val label: String = "", val elapsed: Long = 0,
                           val remaining: Long? = null, val message: String? = null, val step: StepView? = null, val plan: PlannedRun? = null,
                           val scan: BlockScanView? = null) {
    val running get() = phase != PlaygroundPhase.Idle
    val scanning get() = phase == PlaygroundPhase.Scanning
    val recording get() = running && !scanning && phase != PlaygroundPhase.Watching
    val testing get() = recording && step != null
}

// The last bytes of a block. "changed" lists the positions that differed at least once since watching began, and
// "fresh" those that the last reply changed.
class LiveBlock(val bytes: List<Int>, val outcome: TripOutcome, val changed: Set<Int>, val fresh: Set<Int>,
                                     private val times: List<Duration> = emptyList()) {
    // Replies a second. Null when there are too few.
    val rate: Double? get() = if (times.size < 3) null
        else (times.size - 1) / (times.last() - times.first()).toDouble(DurationUnit.SECONDS)

    internal fun next(reply: BlockReply, at: Duration): LiveBlock {
        val raw = reply.raw
        if (reply.outcome != TripOutcome.Value || raw == null) return LiveBlock(bytes, reply.outcome, changed, emptySet(), times)
        val now = if (raw.size == bytes.size) raw.indices.filter { raw[it] != bytes[it] }.toSet() else emptySet()
        return LiveBlock(raw, reply.outcome, changed + now, now, (times + at).takeLast(10))
    }
}

// Watches and records whole blocks. While it has the car no trip and no scan can start, and nothing else is asked.
// It belongs to the app, so a recording survives leaving the screen. Watching does not.
class PlaygroundSession internal constructor(private val scope: CoroutineScope, private val io: CoroutineDispatcher,
                                             private val time: TimeSource, private val trip: TripSession,
                                             private val store: PlaygroundStore?, private val now: () -> Long) {
    private val status = MutableStateFlow(PlaygroundState())
    private val saved = MutableStateFlow<List<BlockRecording>?>(null)
    private val seen = MutableStateFlow<Map<Block, LiveBlock>>(emptyMap())
    val state: StateFlow<PlaygroundState> = status.asStateFlow()
    // The newest first. Null until they were read.
    val recordings: StateFlow<List<BlockRecording>?> = saved.asStateFlow()
    val live: StateFlow<Map<Block, LiveBlock>> = seen.asStateFlow()

    private val clock = time.markNow()
    // Writing and deleting never overlap.
    private val access = Mutex()
    private var link: TripLink? = null
    // The private IDs of this car, for one that is never saved.
    private var ids = emptyList<String>()
    private var running: Run? = null
    // What the main ECU said last, and when. The conditions of a test need it.
    private val latest = mutableMapOf<String, Pair<Double, Duration>>()
    // Whether the page that watches is open.
    private var present = false
    @Volatile private var stopping = false

    private inner class Run(val first: TripLink, val header: RecordingHeader, val plan: PlannedRun?) {
        val steps = plan?.let(::StepRunner)
        // How many steps were saved.
        var written = 0
        val start = time.markNow()
        val elapsed get() = start.elapsedNow().inWholeMilliseconds
        val queue = Channel<ReplyBatch>(1024)
        val over = CompletableDeferred<Unit>()
        var link: TripLink? = null
        var connection = 0
        var sequence = 0L
        // When the car went away.
        var gone: Long? = null
        var writer = false
        var end: TripEnd? = null
        var duration = 0L
        var ticker: Job? = null
    }

    init {
        scope.launch(io) {
            val problem = try {
                store?.recover()
                saved.value = store?.list().orEmpty()
                null
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                saved.value = emptyList()
                failure.message ?: "Cannot open the recordings of the Playground"
            }
            change { it.copy(opened = problem == null && store != null, message = problem) }
        }
    }

    @Synchronized private fun change(next: (PlaygroundState) -> PlaygroundState) { status.value = next(status.value) }

    // Called with the same moments as TripSession.ready.
    @Synchronized internal fun ready(next: TripLink?, privateIds: List<String> = ids) {
        link = next
        ids = privateIds
        change { it.copy(ready = next?.live() == true) }
        val run = running ?: return
        if (run.end != null || next == null || !next.live() || !run.writer) return
        val before = run.link
        if (before == null || before.session !== next.session || before.search != next.search) {
            if (before != null) gap(run)
            run.link = next
            run.connection++
            change { it.copy(phase = PlaygroundPhase.Recording) }
        }
        resume(run)
    }

    // "gone" is false while the car only stopped answering. Watching starts again when the car is back.
    @Synchronized internal fun lost(gone: Boolean) {
        if (gone) link = null
        change { it.copy(ready = false) }
        val run = running
        if (run == null) {
            // A block scan notices it and saves what it has.
            if (gone && !status.value.scanning) release()
            return
        }
        if (run.end != null) return
        if (gone) {
            run.link = null
            change { it.copy(phase = PlaygroundPhase.Waiting) }
        }
        gap(run)
    }

    // Takes the car. Called again whenever the choice changes. A recording keeps its own blocks.
    // False while a trip or a scan runs, and without a car.
    @Synchronized fun watch(blocks: List<Block>): Boolean {
        present = true
        if (running != null) return true
        if (status.value.scanning) return false
        if (!status.value.running && (link?.live() != true || !trip.hold(CarUser.Playground))) return false
        seen.value = seen.value.filterKeys { it in blocks }
        change { it.copy(phase = PlaygroundPhase.Watching, blocks = blocks) }
        return true
    }

    // The page was closed. Only a recording goes on.
    @Synchronized fun leave() {
        present = false
        if (running == null && !status.value.scanning) release()
    }

    // Looks for blocks that no file lists. "save" keeps what was found so far, and is false when it could not.
    // It goes on when its page is closed. False while something else has the car.
    @Synchronized internal fun scan(searches: List<BlockSearch>, full: FullCheck? = null, save: suspend (BlockSearch) -> Boolean): Boolean {
        val next = link?.takeIf { it.live() } ?: return false
        val protocol = (next.session.car.value as? CarState.Answering)?.protocol?.takeIf { it.isCan } ?: return false
        if (running != null || status.value.scanning) return false
        if (!status.value.running && !trip.hold(CarUser.Playground)) return false
        stopping = false
        present = false
        seen.value = emptyMap()
        change { it.copy(phase = PlaygroundPhase.Scanning, blocks = emptyList(), message = null, scan = null) }
        scope.launch {
            var end = BlockScanEnd.Lost
            try {
                end = next.session.exclusively {
                    BlockScan(next.session, protocol, { stopping }, { view -> change { it.copy(scan = view) } }, save)
                        .run(searches.filter { protocol.isEcu(it.ecu) }, full)
                }
            } finally {
                scanned(end)
            }
        }
        return true
    }

    @Synchronized private fun scanned(end: BlockScanEnd) {
        change { it.copy(message = end.label, scan = null) }
        release()
    }

    private fun release() {
        if (!status.value.running) return
        trip.release()
        seen.value = emptyMap()
        latest.clear()
        change { it.copy(phase = PlaygroundPhase.Idle, blocks = emptyList(), label = "", elapsed = 0, remaining = null) }
    }

    // Without a block it holds only the known readings, which every car has. With a plan it becomes a test, and its blocks
    // must be the ones that are watched.
    @Synchronized fun reserve(label: String, plan: PlannedRun? = null): Boolean {
        val first = link?.takeIf { it.live() } ?: return false
        val before = status.value
        if (!before.opened || before.phase != PlaygroundPhase.Watching) return false
        if (plan != null && plan.blocks != before.blocks) return false
        running = Run(first, RecordingHeader(UUID.randomUUID().toString(), first.carId, first.name, label.trim(), now(), first.mainEcu, ids, plan?.test?.id, plan?.order), plan)
        first.session.slot.recording.value = true
        change { it.copy(phase = PlaygroundPhase.Starting, label = label.trim(), elapsed = 0, message = null, step = running?.steps?.view(0), plan = plan) }
        return true
    }

    // The foreground notification must already be posted.
    @Synchronized fun begin() {
        val run = running ?: return
        if (run.ticker != null) return
        run.ticker = scope.launch {
            // The steps of a test need a quicker clock than the words on the screen.
            while (tick(run)) delay(if (run.steps == null) 1.seconds else 200.milliseconds)
        }
        scope.launch(io) { write(run, checkNotNull(store)) }
    }

    @Synchronized private fun tick(run: Run): Boolean {
        if (running !== run || run.end != null) return false
        if (run.link?.current() == false) lost(true)
        val left = run.gone?.let { it + LONGEST_GAP.inWholeMilliseconds - run.elapsed }
        change { it.copy(elapsed = run.elapsed, remaining = left) }
        if (left != null && left <= 0) stop(TripEnd.Lost)
        advance(run)
        return run.end == null
    }

    private fun value(id: String) = latest[id]?.takeIf { clock.elapsedNow() - it.second <= TestLimits.STANDING_AGE_MS.milliseconds }?.first

    // The driver did what the screen asks, or typed a value.
    @Synchronized fun confirm(typed: Double? = null): Boolean {
        val run = running?.takeIf { it.end == null } ?: return false
        val done = run.steps?.confirm(run.elapsed, typed) == true
        if (done) change { it.copy(step = run.steps?.view(run.elapsed)) }
        return done
    }

    private fun advance(run: Run) {
        val steps = run.steps ?: return
        val plan = run.plan ?: return
        if (run.end != null || !run.writer) return
        val problem = if (run.link == null || run.gone != null) "No answer from the car."
            else TestConditions.problem(plan.test.condition, CarNow(value(ENGINE_SPEED), value(ROAD_SPEED), run.first.engineSpeed), steps.begun)
        steps.tick(run.elapsed, latest.keys.mapNotNull { id -> value(id)?.let { id to it } }.toMap(), problem)
        val new = steps.records.drop(run.written)
        if (new.isNotEmpty()) {
            run.written += new.size
            put(run, ReplyBatch(++run.sequence, run.connection, new.first().startMs, new.last().endMs, emptyList(), steps = new))
        }
        change { it.copy(step = steps.view(run.elapsed)) }
        if (steps.over) stop()
    }

    // Times count from the start of the connection, like those of an exchange.
    @Synchronized internal fun heard(session: ScannerSession, sent: Duration, received: Duration, replies: List<BlockReply>) {
        if (!status.value.running || replies.isEmpty()) return
        show(replies)
        remember(replies)
        val run = running ?: return
        if (run.end != null || run.link?.let { it.session === session && it.current() } != true) return
        if (replies.any { it.outcome == TripOutcome.Value }) resume(run)
        val offset = run.start.elapsedNow() - session.elapsed
        // Asked before the recording began.
        if (offset + sent < Duration.ZERO) return
        run.steps?.heard((offset + sent).inWholeMilliseconds, replies.filter { it.outcome == TripOutcome.Value }.mapNotNull { reply ->
            status.value.blocks.find { it.ecu == reply.ecu && it.request == reply.request } })
        put(run, ReplyBatch(++run.sequence, run.connection, (offset + sent).inWholeMilliseconds, (offset + received).inWholeMilliseconds, replies))
    }

    private fun remember(replies: List<BlockReply>) {
        val at = clock.elapsedNow()
        for (reply in replies) {
            val raw = reply.raw ?: continue
            if (reply.outcome != TripOutcome.Value || !reply.request.isStandard || link?.mainEcu?.let { it != reply.ecu } == true) continue
            val layout = MeasurementCatalogue.standard.layouts[reply.request.item]?.takeIf { it.bytes == raw.size } ?: continue
            for ((id, value) in layout.values(raw)) if (value is MeasuredValue.Number) latest[id] = value.value to at
        }
    }

    private fun show(replies: List<BlockReply>) {
        val at = clock.elapsedNow()
        seen.value = seen.value + status.value.blocks.mapNotNull { block ->
            val reply = replies.find { it.ecu == block.ecu && it.request == block.request } ?: return@mapNotNull null
            block to (seen.value[block] ?: LiveBlock(emptyList(), reply.outcome, emptySet(), emptySet(), emptyList())).next(reply, at)
        }
    }

    private fun gap(run: Run) {
        if (run.gone != null) return
        run.gone = run.elapsed
        event(run, "Gap")
    }

    private fun resume(run: Run) {
        if (run.gone == null) return
        run.gone = null
        event(run, "Resumed")
    }

    private fun event(run: Run, text: String) = run.elapsed.let { put(run, ReplyBatch(++run.sequence, run.connection, it, it, emptyList(), text)) }

    private fun put(run: Run, batch: ReplyBatch) {
        if (run.queue.trySend(batch).isFailure) stop(TripEnd.Overflow)
    }

    @Synchronized fun stop(reason: TripEnd = TripEnd.Stopped) {
        // The request on its way is finished first.
        if (status.value.scanning) stopping = true
        val run = running ?: return
        if (run.end != null) return
        run.end = reason
        run.link = null
        run.duration = run.gone?.takeIf { reason == TripEnd.Lost } ?: run.elapsed
        run.first.session.slot.recording.value = false
        run.over.complete(Unit)
        change { it.copy(phase = PlaygroundPhase.Saving, remaining = null) }
        if (run.ticker == null) done(run, "Recording did not start") else run.ticker?.cancel()
    }

    @Synchronized private fun done(run: Run, message: String?) {
        if (running !== run) return
        running = null
        change { it.copy(phase = PlaygroundPhase.Watching, label = "", elapsed = 0, message = message, step = null, plan = null) }
        if (!present || link?.live() != true) release()
    }

    private suspend fun write(run: Run, db: PlaygroundStore) = access.withLock {
        var begun = false
        try {
            if (db.freeBytes() < NEEDED_BYTES) {
                stop(TripEnd.Space)
                done(run, "Recording needs 100 MB free")
                return@withLock
            }
            db.begin(run.header)
            begun = true
            synchronized(this) {
                run.writer = true
                if (run.end == null) ready(link)
            }
            do {
                val over = withTimeoutOrNull(1.seconds) { run.over.await() } != null
                val waiting = generateSequence { run.queue.tryReceive().getOrNull() }.toList()
                if (waiting.isNotEmpty()) db.append(waiting)
                if (!over && db.freeBytes() <= RESERVE_BYTES) stop(TripEnd.Space)
            } while (!over)
            val end = synchronized(this) { checkNotNull(run.end) }
            db.finish(end, run.duration)
            val all = db.list()
            saved.value = all
            done(run, if (all.none { it.header.id == run.header.id }) "Nothing was read, so nothing was saved"
                else end.label.takeIf { end != TripEnd.Stopped })
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            stop(TripEnd.Failed)
            if (begun) runCatching {
                db.finish(TripEnd.Failed, run.duration)
                saved.value = db.list()
            }
            done(run, "Recording failed. What was saved before is kept.")
        }
    }

    // Waits for a recording that is being written.
    fun delete(id: String) {
        val db = store ?: return
        scope.launch(io) {
            access.withLock {
                try {
                    db.delete(id)
                    saved.value = db.list()
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    change { it.copy(message = "The recording could not be deleted") }
                }
            }
        }
    }

    // Null when one of them cannot be read.
    suspend fun replies(recordings: List<BlockRecording>): List<List<RecordedReply>>? = withContext(io) {
        try {
            store?.let { db -> recordings.map { db.read(it.header.id) } }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            null
        }
    }

    suspend fun steps(recording: BlockRecording): List<StepRecord>? = withContext(io) {
        try {
            store?.steps(recording.header.id)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            null
        }
    }

    // The text to share. "alsoPrivate" adds to what was already known when it was recorded. Null when it cannot be read.
    suspend fun report(recording: BlockRecording, alsoPrivate: Collection<String>): String? = withContext(io) {
        try {
            store?.read(recording.header.id)?.let { recordingText(recording, it, PrivateBytes(recording.header.privateIds + alsoPrivate)) }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            null
        }
    }

    private companion object {
        val LONGEST_GAP = 5.minutes
        const val NEEDED_BYTES = 100_000_000L
        const val RESERVE_BYTES = 50_000_000L
    }
}

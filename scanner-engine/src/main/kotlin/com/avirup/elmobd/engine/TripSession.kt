package com.avirup.elmobd.engine

import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.vehicles.FuelModel
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TripPhase(val label: String) {
    Idle("Not recording"), Starting("Starting recording"), Recording("Recording trip"), Waiting("Waiting for the car"),
    Saving("Saving trip")
}

// "opened" is false until the recordings can be used. "scanning" means that a diagnostic scan has the adapter.
data class TripState(val phase: TripPhase = TripPhase.Idle, val opened: Boolean = false, val ready: Boolean = false,
                     val message: String? = null, val last: TripSummary? = null,
                     val elapsed: Long = 0, val remaining: Long? = null, val scanning: Boolean = false) {
    val active get() = phase != TripPhase.Idle
    val polling get() = phase == TripPhase.Recording
    // False again when the recordings cannot be opened. "message" then says why.
    val opening get() = !opened && message == null
}

internal class TripLink(val session: ScannerSession, val search: Long,
                        val carId: String?, val name: String, val mainEcu: String? = null,
                        val provisional: Boolean = false, val fuelModel: () -> FuelModel? = { null }) {
    fun current() = !session.lost.isCompleted && session.pageZero.value?.search == search
    fun live() = current() && session.car.value is CarState.Answering
}

internal class Capture(val link: TripLink, val start: kotlin.time.TimeMark, val connection: Int)

// One clock for both kinds of interruption. The first valid RPM responder owns this timer.
internal class TripTimer {
    var since: Long? = null
        private set
    private var ecu: String? = null
    private var zero = false
    fun lost(at: Long) { if (since == null) since = at }
    fun rpm(source: String, value: Double, at: Long) {
        if (ecu == null) ecu = source
        if (ecu != source) return
        if (value == 0.0) {
            lost(at)
            zero = true
        } else if (value > 0) {
            since = null
            zero = false
        }
    }
    fun remaining(at: Long) = since?.let { it + 5.minutes.inWholeMilliseconds - at }
    val reason get() = if (zero) TripEnd.EngineOff else TripEnd.Lost
}

class TripSession internal constructor(private val scope: CoroutineScope, private val io: CoroutineDispatcher,
                                       private val time: TimeSource, private val store: TripStore?,
                                       private val now: () -> Long) {
    private val status = MutableStateFlow(TripState())
    val state = status.asStateFlow()
    private var link: TripLink? = null
    private var running: Run? = null
    // A diagnostic scan and a trip never share the adapter.
    private var held = false

    private inner class Run(val first: TripLink) {
        val header = TripHeader(UUID.randomUUID().toString(), first.carId, first.name, now(), first.mainEcu, first.fuelModel())
        val resolved = CompletableDeferred<TripHeader>()
        val start = time.markNow()
        val elapsed get() = start.elapsedNow().inWholeMilliseconds
        val timer = TripTimer()
        val queue = Channel<SampleBatch>(256)
        val changed = Channel<Unit>(Channel.CONFLATED)
        var capture: Capture? = null
        var connection = 0
        var sequence = 0L
        var gap = false
        var writer = false
        var end: TripEnd? = null
        var duration = 0L
        var finished = 0L
        var clock: Job? = null
    }

    init {
        if (store != null) scope.launch(io) {
            try {
                val last = store.recover()
                synchronized(this@TripSession) {
                    status.value = TripState(opened = true, last = last)
                    ready(link)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                status.value = TripState(message = failure.message ?: "Cannot open recordings")
            }
        }
    }

    // A serial can enable recording before the final VIN reply.
    @Synchronized internal fun ready(next: TripLink?) {
        link = next
        val run = running
        if (run == null) {
            status.value = status.value.let { it.copy(ready = it.opened && !held && next?.live() == true, scanning = held) }
            return
        }
        if (run.first.provisional && next != null && !next.provisional &&
            next.session.slot === run.first.session.slot && !run.resolved.isCompleted) {
            run.resolved.complete(run.header.copy(carId = next.carId, name = next.name,
                mainEcu = next.mainEcu, fuelModel = next.fuelModel()))
        }
        if (run.end != null || next == null || !next.live()) return
        if (!run.writer) return
        val previous = run.capture?.link
        if (previous != null && previous.session === next.session && previous.search == next.search) {
            if (run.gap) closeGap(run)
            return
        }
        if (previous != null) {
            lost(true)
            link = next
            if (run.end != null) return
        }
        // An automatic retry belongs to this trip (R19).
        run.capture = Capture(next, run.start, ++run.connection)
        status.value = status.value.copy(phase = TripPhase.Recording)
        if (run.gap) closeGap(run)
    }

    // False while a trip runs, recovers or is being saved. No trip can start until release.
    @Synchronized internal fun hold(): Boolean {
        if (held || running != null || (store != null && status.value.opening)) return false
        held = true
        ready(link)
        return true
    }

    @Synchronized internal fun release() {
        held = false
        ready(link)
    }

    private fun closeGap(run: Run) {
        run.gap = false
        event(run, "Resumed")
    }

    private var editing = false

    // Serialize history writes with recording without holding the scanner lock during disk I/O.
    suspend fun editHistory(id: String, note: String?) = withContext(io) {
        synchronized(this@TripSession) {
            check(status.value.opened && running == null && !editing)
            editing = true
        }
        try {
            val latest = checkNotNull(store).edit(id, note)
            synchronized(this@TripSession) { status.value = status.value.copy(last = latest) }
        } finally {
            synchronized(this@TripSession) { editing = false }
        }
    }

    @Synchronized fun reserve(): Boolean {
        val first = link ?: return false
        if (editing || held || !status.value.opened || running != null || !first.live()) return false
        running = Run(first)
        first.session.slot.recording.value = true
        status.value = TripState(TripPhase.Starting, opened = true, last = status.value.last)
        return true
    }

    // The foreground notification must already be posted.
    @Synchronized fun begin() {
        val run = running ?: return
        if (run.clock != null) return
        run.clock = scope.launch {
            while (isActive) {
                val wait = synchronized(this@TripSession) {
                    if (running !== run || run.end != null) return@launch
                    tick(run)
                    minOf(1000L, status.value.remaining ?: 1000L)
                }
                delay(wait)
            }
        }
        scope.launch(io) { write(run, checkNotNull(store)) }
    }

    private fun tick(run: Run) {
        val capture = run.capture
        if (capture != null && !capture.link.current()) lost(true)
        val at = run.elapsed
        val left = run.timer.remaining(at)
        status.value = status.value.copy(elapsed = at, remaining = left)
        if (left != null && left <= 0) stop(run.timer.reason)
    }

    @Synchronized internal fun lost(recheck: Boolean) {
        ready(null)
        val run = running ?: return
        if (run.end != null) return
        if (recheck) {
            run.capture = null
            status.value = status.value.copy(phase = TripPhase.Waiting)
        }
        if (!run.gap) {
            run.gap = true
            run.timer.lost(run.elapsed)
            event(run, "Gap")
        }
    }

    @Synchronized internal fun capture(session: ScannerSession): Capture? =
        running?.capture?.takeIf { it.link.session === session && it.link.current() }

    @Synchronized internal fun accept(token: Capture, sent: Long, received: Long, samples: List<TripSample>) {
        val run = running ?: return
        if (run.capture !== token || !token.link.current() || sent < 0 || samples.isEmpty()) return
        if ((run.timer.remaining(received) ?: 1L) <= 0) {
            stop(run.timer.reason)
            return
        }
        if (run.gap && token.link.live()) closeGap(run)
        for (sample in samples) {
            val value = sample.value as? MeasuredValue.Number ?: continue
            if (sample.channel.field.id == "engine.rpm") run.timer.rpm(sample.channel.ecu, value.value, received)
        }
        enqueue(run, SampleBatch(++run.sequence, token.connection, sent, received, samples))
    }

    private fun event(run: Run, text: String) {
        val at = run.elapsed
        enqueue(run, SampleBatch(++run.sequence, run.connection, at, at, emptyList(), text))
    }

    private fun enqueue(run: Run, batch: SampleBatch) {
        if (run.queue.trySend(batch).isFailure) stop(TripEnd.Overflow)
        else run.changed.trySend(Unit)
    }

    @Synchronized fun stop(reason: TripEnd = TripEnd.Stopped) {
        val run = running ?: return
        if (run.end != null) return
        run.end = reason
        run.capture = null
        run.first.session.slot.recording.value = false
        run.finished = run.elapsed
        run.duration = if (reason == TripEnd.EngineOff || reason == TripEnd.Lost)
            run.timer.since ?: run.finished else run.finished
        run.queue.close()
        run.changed.close()
        run.clock?.cancel()
        status.value = status.value.copy(phase = TripPhase.Saving)
        if (run.clock == null) done(run, null, "Recording did not start")
    }

    @Synchronized private fun done(run: Run, summary: TripSummary?, message: String?) {
        if (running !== run) return
        running = null
        status.value = TripState(opened = true, ready = link?.live() == true, last = summary ?: status.value.last, message = message)
    }

    private suspend fun write(run: Run, db: TripStore) {
        var checkpoint = 0L
        var opened = false
        try {
            if (db.freeBytes() < 100_000_000L) {
                stop(TripEnd.Space)
                done(run, null, "Recording needs 100 MB free")
                return
            }
            var pendingCar = run.first.provisional
            db.begin(if (pendingCar) run.header.copy(carId = null, name = "Unknown car", mainEcu = null, fuelModel = null)
                else run.header)
            opened = true
            synchronized(this) {
                run.writer = true
                if (run.end == null) ready(link)
            }
            val pending = mutableListOf<SampleBatch>()
            while (true) {
                var closed = false
                val flush = time.markNow() + 1.seconds
                var count = 0
                while (count < 100 && flush.hasNotPassedNow()) {
                    val result = run.queue.tryReceive()
                    if (result.isClosed) {
                        closed = true
                        break
                    }
                    val item = result.getOrNull()
                    if (item == null) {
                        // Only the wake-up can race a timeout. The batch stays in the queue.
                        withTimeoutOrNull(-flush.elapsedNow()) { run.changed.receiveCatching() }
                    } else {
                        pending.add(item)
                        count += item.samples.size
                    }
                }
                if (pending.isNotEmpty()) {
                    db.append(pending.toList())
                    checkpoint = pending.last().sequence
                    pending.clear()
                }
                if (pendingCar && (closed || run.resolved.isCompleted)) {
                    val final = withTimeoutOrNull(Timing.DISCOVERY) { run.resolved.await() }
                    db.identify(final ?: run.header)
                    pendingCar = false
                }
                if (closed) break
                if (db.freeBytes() <= 50_000_000L) stop(TripEnd.Space)
            }
            val end = synchronized(this) { checkNotNull(run.end) }
            db.finish(end, run.duration, run.finished)
            val result = try {
                db.summary()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                done(run, null, "${end.label}. Trip summary unavailable")
                return
            }
            done(run, result, when {
                end == TripEnd.Overflow -> "Writer fell behind. Last saved batch: $checkpoint"
                result == null -> "No readings to save"
                else -> end.label
            })
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            stop(TripEnd.Failed)
            val partial = if (opened) runCatching {
                db.finish(TripEnd.Failed, run.duration, run.finished)
                db.summary()
            }.getOrNull() else null
            done(run, partial, "Recording failed. Last saved batch: $checkpoint")
        }
    }
}

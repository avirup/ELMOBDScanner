package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

// How often a reading is asked. Slow after several misses. Stopped when the ECU refused it for good.
enum class Pace { Normal, Slow, Stopped }

// One wanted value. "sample" is the last good value with its time and source, or why there never was one.
@ConsistentCopyVisibility
data class Reading internal constructor(
    val capability: Capability, val sample: Evidence<MeasuredValue>, val stale: Boolean, val pace: Pace
)

// Reads what is wanted over one connection. "time" measures ages, and "now" is only for display.
internal class LiveMonitor(private val session: ScannerSession,
                  time: TimeSource = TimeSource.Monotonic, private val now: () -> Long = System::currentTimeMillis) {
    var trip: TripSession? = null
    var history: LiveHistory? = null
    var playground: PlaygroundSession? = null
    private val started = AtomicBoolean()
    private val start = time.markNow()
    private val lock = Any()
    private val schedule = LiveSchedule()
    private val shown = MutableStateFlow<Map<ValueKey, Reading>>(emptyMap())
    private val changed = Channel<Unit>(Channel.CONFLATED)

    val readings: StateFlow<Map<ValueKey, Reading>> = shown.asStateFlow()

    // Replaces the previous wishes. Values that are still wanted stay.
    fun want(wanted: Map<Capability, Urgency>, blocks: Map<Block, Urgency> = emptyMap()) {
        update { schedule.want(session.vehicle, wanted, start.elapsedNow(), blocks) }
        changed.trySend(Unit)
    }

    // Returns when the connection ends. Live values never outlive it.
    suspend fun run() {
        check(started.compareAndSet(false, true)) { "This monitor already has a worker" }
        try {
            coroutineScope {
                val work = listOf(launch { read() }, launch {
                    while (true) {
                        readings.first { values -> values.values.any { !it.stale && it.sample is Evidence.Known } }
                        delay(Timing.AGING)
                        update { }
                    }
                })
                session.lost.await()
                work.forEach { it.cancel() }
            }
        } finally {
            update {
                schedule.forget()
                history?.cut(session.vehicle)
            }
        }
    }

    private suspend fun read() {
        while (true) {
            val can = (session.car.value as? CarState.Answering)?.protocol?.isCan == true
            val plan = when (val next = synchronized(lock) { schedule.next(start.elapsedNow(), can) }) {
                is LiveSchedule.Plan -> next
                is LiveSchedule.Wait -> {
                    withTimeoutOrNull(next.duration) { changed.receive() }
                    continue
                }
            }
            val token = trip?.capture(session)
            when (val result = ask(plan) ?: continue) {
                is ExchangeResult.LinkLost, is ExchangeResult.TimedOut -> return
                // Nothing was sent. The session sends again once the driver has searched for the car.
                ExchangeResult.NoCar -> {
                    update { schedule.retry(plan) }
                    session.car.first { it is CarState.Answering || it is CarState.Quiet }
                }
                ExchangeResult.Impossible -> update { schedule.impossible(plan) }
                // A restart gives no answers. Use the usual group fallback and single-request backoff.
                ExchangeResult.Unavailable, ExchangeResult.Restarted, is ExchangeResult.Replied -> {
                    val exchange = (result as? ExchangeResult.Replied)?.takeUnless { it.restarted }?.exchange
                    val answers = exchange?.car?.answers.orEmpty()
                    val samples = if (token != null && exchange != null) mutableListOf<TripSample>() else null
                    val whole = mutableListOf<BlockReply>()
                    // When the reply arrived, on the clock of the history.
                    val arrived = history?.let { it.now - session.elapsed + (exchange?.received ?: session.elapsed) }
                    val poll = update {
                        schedule.take(plan, answers, start.elapsedNow(), now(), session.firmware, { wish, value ->
                            if (arrived != null) remember(wish, value, arrived)
                        }, { target, outcome, raw ->
                            whole += BlockReply(target.protocol, target.ecu, target.request, outcome, raw)
                        }) { wish, value, outcome, raw ->
                            val cap = wish.capability
                            samples?.add(TripSample(
                                TripChannel(cap.ecu, cap.protocol.code.toString(), cap.request.wire, cap.measurement,
                                    cap.confirmed, cap.file?.id, cap.file?.version, cap.source.name),
                                value, outcome, raw, resumed = wish.firstCapture()))
                        }
                    }
                    if (exchange != null) playground?.heard(session, exchange.sent, exchange.received, whole)
                    if (token != null && exchange == null) {
                        val at = token.start.elapsedNow().inWholeMilliseconds
                        trip?.accept(token, at, at, emptyList(), poll)
                    }
                    if (token != null && exchange != null && samples != null) {
                        // Exchange timestamps start at link open. Keep the wire order for the RPM source.
                        val offset = token.start.elapsedNow() - session.elapsed
                        trip?.accept(token, (offset + exchange.sent).inWholeMilliseconds,
                            (offset + exchange.received).inWholeMilliseconds,
                            samples.sortedBy { sample -> answers.indexOfFirst { it.ecu == sample.channel.ecu } }, poll)
                    }
                }
            }
        }
    }

    // Codes and flags have no line. "Not available" ends one.
    private fun remember(wish: LiveSchedule.Wish, value: MeasuredValue?, at: Duration) {
        val cap = wish.capability
        when (value) {
            is MeasuredValue.Number -> history?.add(cap.vehicle, cap.key, value.value, at, wish.urgency.lasts)
            MeasuredValue.NotAvailable -> history?.cut(cap.vehicle, cap.key)
            else -> {}
        }
    }

    // Cancellation removes a queued command. The session finishes any exchange already on the wire.
    private suspend fun ask(plan: LiveSchedule.Plan) = coroutineScope {
        val request = async(start = CoroutineStart.LAZY) { session.ask(plan.command, Lane.Live) }
        while (!request.isCompleted) {
            if (!synchronized(lock) { schedule.stillWanted(plan) }) {
                request.cancel()
                return@coroutineScope null
            }
            select<Unit> {
                request.onJoin { }
                changed.onReceive { }
            }
        }
        request.await()
    }

    private fun <T> update(change: () -> T) = synchronized(lock) {
        change().also { shown.value = schedule.readings(start.elapsedNow()) }
    }
}

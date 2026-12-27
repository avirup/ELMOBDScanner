package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmDecoder
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.Protocol
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.onFailure
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// What each ECU said. No answers means that none was heard, not that the car lacks something.
class CarReply(val protocol: Protocol, val answers: List<EcuAnswer<Map<Int, List<Int>>>>)

// One completed request. Times count from the same start as the wire log. "car" is only there once a
// session has decoded the reply.
class Exchange<out T>(val command: Command<T>, val raw: String, val reply: ElmReply,
                      val sent: Duration, val received: Duration, val interrupted: Boolean,
                      val car: CarReply? = null) {
    val value: T by lazy { command.value(reply) }
    val latency get() = received - sent
    internal fun with(car: CarReply) = Exchange(command, raw, reply, sent, received, interrupted, car)
}

sealed interface ExchangeResult<out T> {
    // The prompt arrived. The reply can still be an error such as NO DATA.
    class Replied<T>(val exchange: Exchange<T>) : ExchangeResult<T>
    // No prompt in time. A late reply could answer the wrong request, so the link is closed.
    data class TimedOut(val command: String, val after: Duration) : ExchangeResult<Nothing>
    // "detail" is only for the log.
    data class LinkLost(val reason: LinkLoss, val detail: String) : ExchangeResult<Nothing>
    // Nothing was sent, because an earlier request never finished.
    data object OutOfStep : ExchangeResult<Nothing>
    // Nothing was sent, because the adapter restarted by itself and lost its settings. The link still works.
    data class Restarted(val canBlocked: Boolean) : ExchangeResult<Nothing>
    // Nothing was sent, because the last search found no readable car. It waits until someone searches again.
    data object NoCar : ExchangeResult<Nothing>
}

// Null when the adapter replied.
internal val ExchangeResult<*>.failure: ExchangeResult<Nothing>? get() = when (this) {
    is ExchangeResult.Replied -> null
    is ExchangeResult.TimedOut -> this
    is ExchangeResult.LinkLost -> this
    is ExchangeResult.Restarted -> this
    ExchangeResult.OutOfStep -> ExchangeResult.OutOfStep
    ExchangeResult.NoCar -> ExchangeResult.NoCar
}

internal val ExchangeResult<*>.restarted
    get() = this is ExchangeResult.Restarted || (this is ExchangeResult.Replied && exchange.reply.restarted)

internal val ExchangeResult<*>.stopped
    get() = this is ExchangeResult.Replied && exchange.reply.error == AdapterError.Stopped

enum class LinkLoss {
    ClosedByApp,
    // It could not be opened. The adapter is off, out of range or used by another app.
    Unreachable,
    // Bluetooth failed, or the adapter lost power or went out of range.
    Disconnected,
    NoPrompt,
    // A running command was cancelled, so its reply could answer the next one.
    Abandoned,
    // More text or prompts than any real reply.
    Flooded,
    // The adapter announced that it is switching itself off.
    Asleep,
    // A complete reply was about something else, so later replies could be wrong too.
    Mismatch,
    // Without headers nobody can tell which ECU answered.
    NoHeaders,
    // The adapter restarts again and again. Usually bad power.
    Unstable
}

internal class LinkFailure(val reason: LinkLoss, override val message: String) : IOException(message)

class WireEvent(val at: Duration, val kind: Kind, val text: String) {
    enum class Kind { Sent, Received, Interrupt, Stray, Note }
}

// Collects bytes into replies. The prompt ends a reply and is not part of it.
internal class PromptReader(private val limit: Int = 16 * 1024) {
    private val text = StringBuilder()
    // What came after the last prompt.
    val unfinished get() = text.toString()
    fun feed(bytes: ByteArray): List<String> = buildList {
        for (b in bytes) {
            if (b == '>'.code.toByte()) {
                add(text.toString())
                text.clear()
            } else {
                if (text.length >= limit) throw LinkFailure(LinkLoss.Flooded, "The adapter sent too much without a prompt")
                text.append((b.toInt() and 0xFF).toChar())
            }
        }
    }
}

// Sends one command at a time over one open connection and pairs it with its reply.
// Deciding which command goes next belongs to the request queue.
@OptIn(ExperimentalCoroutinesApi::class)
class CommandExecutor(private val transport: Transport, private val scope: CoroutineScope,
                      time: TimeSource, private val log: (WireEvent) -> Unit = {}) {
    private class Frame(val text: String, val at: Duration)
    private enum class Step { Ready, Lost }

    private val start = time.markNow()
    internal val elapsed get() = start.elapsedNow()
    private val started = AtomicBoolean()
    private val frames = Channel<Frame>(FRAME_LIMIT)
    @Volatile private var overflow = false
    // The reader records faults even if the connection ends before the next request.
    @Volatile internal var canFaults = 0L
        private set
    // Only the command holding turn touches this count.
    private var strays = 0
    private val turn = Mutex()
    private var step = Step.Ready
    private val loss = CompletableDeferred<LinkLoss>()

    // Completes as soon as the link is lost, also while nothing is being asked. The first reason counts.
    val lost: Deferred<LinkLoss> = loss

    // Call once, after the transport is open.
    fun start() {
        if (!started.compareAndSet(false, true)) return
        // Undispatched, so nothing the adapter sends can arrive before someone listens.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val reader = PromptReader()
            // Stays like this when the scope is cancelled.
            var failure = LinkFailure(LinkLoss.ClosedByApp, "Connection closed")
            try {
                while (true) {
                    val bytes = transport.read() ?: break
                    val texts = reader.feed(bytes)
                    for (text in texts) {
                        if (ElmDecoder.reportsCanFault(text)) canFaults++
                        if (frames.trySend(Frame(text, start.elapsedNow())).isFailure) {
                            // A closed channel still delivers buffered frames. Reject them too.
                            overflow = true
                            throw LinkFailure(LinkLoss.Flooded, OVERFLOW)
                        }
                    }
                    // Checked last, so a good reply before the warning still counts.
                    if ((texts + reader.unfinished).any(ElmDecoder::fallsAsleep))
                        throw LinkFailure(LinkLoss.Asleep, "The adapter is switching itself off")
                }
                failure = LinkFailure(LinkLoss.Disconnected, "The adapter closed the connection")
            } catch (e: IOException) {
                failure = e.asFailure()
            } finally {
                loss.complete(failure.reason)
                frames.close(failure)
                transport.close()
            }
        }
    }

    fun close(reason: LinkLoss = LinkLoss.ClosedByApp) {
        loss.complete(reason)
        transport.close()
    }

    suspend fun <T> execute(command: Command<T>): ExchangeResult<T> = run(command, null)

    // Sends one space if no reply came within "after". An ELM327 abandons its current request on
    // any character. A space is harmless if the adapter reads it as part of the next command,
    // unlike a carriage return, which repeats the last one.
    suspend fun <T> executeInterrupted(command: Command<T>, after: Duration): ExchangeResult<T> = run(command, after)

    // Installed by the session before it releases a pending ECU reply to the caller.
    private class Pending(var until: Duration, val waiting: (ElmReply) -> Boolean)
    private var pending: Pending? = null

    internal fun expectLateReply(received: Duration, waiting: (ElmReply) -> Boolean) {
        pending = Pending(received + Timing.MORE_TIME, waiting)
    }

    // Cached setup decisions need the same restart and loss checks as a wire command.
    internal suspend fun checkPending(): ExchangeResult<Nothing>? = withTurn { null }

    private suspend fun <T> withTurn(send: suspend () -> ExchangeResult<T>?): ExchangeResult<T>? = turn.withLock {
        if (step == Step.Lost) return@withLock ExchangeResult.OutOfStep
        step = Step.Lost
        strays = 0
        var restarted = false
        var canBlocked = false
        try {
            val late = pending
            pending = null
            while (true) {
                val waiting = frames.tryReceive()
                if (overflow) throw LinkFailure(LinkLoss.Flooded, OVERFLOW)
                if (waiting.isClosed) throw (waiting.exceptionOrNull() ?: IOException("Connection lost"))
                val frame = waiting.getOrNull()
                    ?: (if (late != null && !restarted) await(late.until) else null)
                    ?: break
                stray(frame)
                val reply = ElmDecoder.decode("", frame.text)
                if (reply.restarted) restarted = true
                if (reply.canBlocked) canBlocked = true
                if (!restarted && late != null && late.waiting(reply)) late.until = frame.at + Timing.MORE_TIME
            }
            if (loss.isCompleted) return@withLock ExchangeResult.LinkLost(loss.getCompleted(), "Connection ended")
            if (restarted) {
                step = Step.Ready
                return@withLock ExchangeResult.Restarted(canBlocked)
            }
            send().also { if (it == null || it is ExchangeResult.Replied) step = Step.Ready }
        } catch (e: IOException) {
            val failure = e.asFailure()
            loss.complete(failure.reason)
            ExchangeResult.LinkLost(loss.getCompleted(), failure.message)
        } finally {
            // Nothing can be sent any more, so the adapter must not stay occupied.
            if (step == Step.Lost) {
                // Every other way to get here has already given its reason.
                loss.complete(LinkLoss.Abandoned)
                transport.close()
            }
        }
    }

    private suspend fun <T> run(command: Command<T>, interruptAfter: Duration?): ExchangeResult<T> =
        checkNotNull(withTurn {
            val sent = start.elapsedNow()
            if (!send(command.wire + "\r", WireEvent.Kind.Sent, command.wire, command.timeout))
                return@withTurn timedOut(command, command.timeout)
            var interrupted = false
            var frame = await(sent + (interruptAfter ?: command.timeout))
            if (frame == null && interruptAfter != null) {
                interrupted = true
                val asked = start.elapsedNow()
                if (send(" ", WireEvent.Kind.Interrupt, "space", interruptLimit)) frame = await(asked + interruptLimit)
            }
            if (frame == null) return@withTurn timedOut(command, start.elapsedNow() - sent)
            log(WireEvent(frame.at, WireEvent.Kind.Received, frame.text))
            val reply = ElmDecoder.decode(command.wire, frame.text)
            ExchangeResult.Replied(Exchange(command, frame.text, reply, sent, frame.at, interrupted))
        })

    private fun timedOut(command: Command<*>, after: Duration): ExchangeResult.TimedOut {
        loss.complete(LinkLoss.NoPrompt)
        return ExchangeResult.TimedOut(command.wire, after)
    }

    private fun IOException.asFailure() =
        this as? LinkFailure ?: LinkFailure(LinkLoss.Disconnected, message ?: "Connection lost")

    private suspend fun send(text: String, kind: WireEvent.Kind, label: String, limit: Duration): Boolean {
        val began = start.elapsedNow()
        var written = false
        try {
            written = withTimeoutOrNull(limit) {
                transport.write(text.toByteArray(Charsets.US_ASCII))
                true
            } ?: false
            return written
        } finally {
            // A failed or cancelled write may have sent some bytes.
            if (written) log(WireEvent(began, kind, label))
            else log(WireEvent(began, WireEvent.Kind.Note, "Write unconfirmed: $label"))
        }
    }

    private fun stray(frame: Frame) {
        if (++strays > STRAY_LIMIT) throw LinkFailure(LinkLoss.Flooded, "Too many unsolicited prompts")
        log(WireEvent(frame.at, WireEvent.Kind.Stray, frame.text))
    }

    // A blank reply is a leftover prompt and never answers a request. Nor does a lone sleep warning.
    private suspend fun await(until: Duration): Frame? {
        while (true) {
            val left = until - start.elapsedNow()
            if (!left.isPositive()) return null
            // select never drops a reply that arrives at the same moment as the timeout.
            val frame = select<Frame?> {
                frames.onReceiveCatching { got ->
                    got.onFailure { throw it ?: IOException("Connection lost") }.getOrNull()
                }
                onTimeout(left) { null }
            } ?: return null
            if (overflow) throw LinkFailure(LinkLoss.Flooded, OVERFLOW)
            if (!ElmDecoder.saysNothing(frame.text)) return frame
            stray(frame)
        }
    }

    private companion object {
        const val FRAME_LIMIT = 32
        const val STRAY_LIMIT = 16
        const val OVERFLOW = "Adapter reply queue overflow"
        val interruptLimit = 3.seconds
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.ElmDecoder
import com.avirup.elmobd.core.ElmReply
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

// Returns the latest outstanding ECU deadline, or null if this exchange is complete.
internal typealias ReplyDeadline = (ElmReply, Duration) -> Duration?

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
internal class CommandExecutor(private val transport: Transport, private val scope: CoroutineScope,
                      time: TimeSource, private val log: (WireEvent) -> Unit = {}) {
    private class Frame(val text: String, val at: Duration) {
        val parsed = ElmDecoder.frame(text)
    }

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
                    var asleep = false
                    for (text in texts) {
                        val frame = Frame(text, elapsed)
                        if (frame.parsed.asleep) asleep = true
                        if (frame.parsed.canBlocked) canFaults++
                        if (frames.trySend(frame).isFailure) {
                            // A closed channel still delivers buffered frames. Reject them too.
                            overflow = true
                            throw LinkFailure(LinkLoss.Flooded, OVERFLOW)
                        }
                    }
                    // Checked last, so a good reply before the warning still counts.
                    if (asleep || ElmDecoder.fallsAsleep(reader.unfinished))
                        throw LinkFailure(LinkLoss.Asleep, "The adapter is switching itself off")
                }
                failure = LinkFailure(LinkLoss.Disconnected, "The adapter closed the connection")
            } catch (e: IOException) {
                failure = e.asFailure()
            } finally {
                close(failure.reason)
                frames.close(failure)
            }
        }
    }

    fun close(reason: LinkLoss = LinkLoss.ClosedByApp) {
        if (loss.complete(reason)) transport.close()
    }

    // "waiting" says whether a reply only asks for more time. Later replies then belong to this exchange,
    // and nothing else is sent until they arrive or the time is up.
    suspend fun <T> execute(command: Command<T>, waiting: ReplyDeadline? = null): ExchangeResult<T> =
        run(command, null, waiting)

    // Sends one space if no reply came within "after". An ELM327 abandons its current request on
    // any character. A space is harmless if the adapter reads it as part of the next command,
    // unlike a carriage return, which repeats the last one.
    suspend fun <T> executeInterrupted(command: Command<T>, after: Duration): ExchangeResult<T> =
        run(command, after, null)

    // Cached setup decisions need the same restart and loss checks as a wire command.
    internal suspend fun checkPending(): ExchangeResult.Failure? {
        if (!loss.isCompleted && frames.isEmpty) return null
        return withTurn<Nothing> { null } as? ExchangeResult.Failure
    }

    private suspend fun <T> withTurn(send: suspend () -> ExchangeResult<T>?): ExchangeResult<T>? = turn.withLock {
        if (loss.isCompleted) return@withLock ExchangeResult.LinkLost(loss.await(), "Connection ended")
        strays = 0
        var restarted = false
        try {
            while (true) {
                val waiting = frames.tryReceive()
                if (overflow) throw LinkFailure(LinkLoss.Flooded, OVERFLOW)
                if (waiting.isClosed) throw (waiting.exceptionOrNull() ?: IOException("Connection lost"))
                val frame = waiting.getOrNull() ?: break
                stray(frame)
                if (ElmDecoder.decode("", frame.parsed).restarted) restarted = true
            }
            if (loss.isCompleted) return@withLock ExchangeResult.LinkLost(loss.await(), "Connection ended")
            if (restarted) return@withLock ExchangeResult.Restarted
            send()
        } catch (e: IOException) {
            val failure = e.asFailure()
            close(failure.reason)
            ExchangeResult.LinkLost(loss.await(), failure.message)
        } catch (failure: Throwable) {
            close(LinkLoss.Abandoned)
            throw failure
        }
    }

    private suspend fun <T> run(command: Command<T>, interruptAfter: Duration?,
                                waiting: ReplyDeadline?): ExchangeResult<T> =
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
            log.record(WireEvent(frame.at, WireEvent.Kind.Received, frame.text))
            var reply = ElmDecoder.decode(command.wire, frame.parsed)
            var raw = frame.text
            var received = frame.at
            var part = reply
            while (!part.restarted) {
                val until = waiting?.invoke(part, received) ?: break
                val more = await(until) ?: break
                countStray()
                log.record(WireEvent(more.at, WireEvent.Kind.Received, more.text))
                part = ElmDecoder.decode("", more.parsed)
                if (part.restarted) return@withTurn ExchangeResult.Restarted
                reply = reply.copy(lines = reply.lines + part.lines, error = part.error ?: reply.error,
                    searched = reply.searched || part.searched)
                raw += "\r" + more.text
                received = more.at
            }
            ExchangeResult.Replied(Exchange(command, raw, reply, sent, received, interrupted))
        })

    private fun timedOut(command: Command<*>, after: Duration): ExchangeResult.TimedOut {
        close(LinkLoss.NoPrompt)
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
            if (written) log.record(WireEvent(began, kind, label))
            else log.record(WireEvent(began, WireEvent.Kind.Note, "Write unconfirmed: $label"))
        }
    }

    private fun countStray() {
        if (++strays > STRAY_LIMIT) throw LinkFailure(LinkLoss.Flooded, "Too many extra prompts")
    }

    private fun stray(frame: Frame) {
        countStray()
        log.record(WireEvent(frame.at, WireEvent.Kind.Stray, frame.text))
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
            if (!frame.parsed.empty) return frame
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

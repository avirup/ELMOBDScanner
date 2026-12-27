package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.ElmDecoder
import com.avirup.elmobd.core.ElmReply
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.onFailure
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// One completed request. Times count from the same start as the wire log.
class Exchange<out T>(val command: Command<T>, val raw: String, val reply: ElmReply, val value: T,
                      val sent: Duration, val received: Duration, val interrupted: Boolean) {
    val latency get() = received - sent
}

sealed interface ExchangeResult<out T> {
    // The prompt arrived. The reply can still be an error such as NO DATA.
    class Replied<T>(val exchange: Exchange<T>) : ExchangeResult<T>
    // No prompt in time. A late reply could answer the wrong request, so the link is closed.
    data class TimedOut(val command: String, val after: Duration) : ExchangeResult<Nothing>
    data class LinkLost(val reason: String) : ExchangeResult<Nothing>
    // Nothing was sent, because an earlier request never finished.
    data object OutOfStep : ExchangeResult<Nothing>
}

class WireEvent(val at: Duration, val kind: Kind, val text: String) {
    enum class Kind { Sent, Received, Interrupt, Stray, Note }
}

// Collects bytes into replies. The prompt ends a reply and is not part of it.
internal class PromptReader(private val limit: Int = 16 * 1024) {
    private val text = StringBuilder()
    fun feed(bytes: ByteArray): List<String> = buildList {
        for (b in bytes) {
            if (b == '>'.code.toByte()) {
                add(text.toString())
                text.clear()
            } else {
                if (text.length >= limit) throw IOException("The adapter sent too much without a prompt")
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
    private val frames = Channel<Frame>(Channel.UNLIMITED)
    private val turn = Mutex()
    private var step = Step.Ready

    // Call once, after the transport is open.
    fun start() {
        // Undispatched, so nothing the adapter sends can arrive before someone listens.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val reader = PromptReader()
            var reason = "The adapter closed the connection"
            try {
                while (true) {
                    val bytes = transport.read() ?: break
                    for (text in reader.feed(bytes)) frames.trySend(Frame(text, start.elapsedNow()))
                }
            } catch (e: IOException) {
                reason = e.message ?: reason
            } finally {
                frames.close(IOException(reason))
                transport.close()
            }
        }
    }

    fun close() = transport.close()

    suspend fun <T> execute(command: Command<T>): ExchangeResult<T> = run(command, null)

    // Sends one space if no reply came within "after". An ELM327 abandons its current request on
    // any character. A space is harmless if the adapter reads it as part of the next command,
    // unlike a carriage return, which repeats the last one.
    suspend fun <T> executeInterrupted(command: Command<T>, after: Duration): ExchangeResult<T> = run(command, after)

    private suspend fun <T> run(command: Command<T>, interruptAfter: Duration?): ExchangeResult<T> = turn.withLock {
        if (step == Step.Lost) return@withLock ExchangeResult.OutOfStep
        while (true) {
            val waiting = frames.tryReceive()
            // The link dropped since the last command. Sending now would hide the real reason.
            if (waiting.isClosed)
                return@withLock ExchangeResult.LinkLost(waiting.exceptionOrNull()?.message ?: "Connection lost")
            val stray = waiting.getOrNull() ?: break
            log(WireEvent(stray.at, WireEvent.Kind.Stray, stray.text))
        }
        // Stays Lost if anything below fails or is cancelled while the adapter may still be working.
        step = Step.Lost
        val sent = start.elapsedNow()
        try {
            if (!send(command.wire + "\r", WireEvent.Kind.Sent, command.wire, command.timeout))
                return@withLock ExchangeResult.TimedOut(command.wire, command.timeout)
            var interrupted = false
            var frame = await(sent + (interruptAfter ?: command.timeout))
            if (frame == null && interruptAfter != null) {
                interrupted = true
                val asked = start.elapsedNow()
                if (send(" ", WireEvent.Kind.Interrupt, "space", interruptLimit)) frame = await(asked + interruptLimit)
            }
            if (frame == null) return@withLock ExchangeResult.TimedOut(command.wire, start.elapsedNow() - sent)
            log(WireEvent(frame.at, WireEvent.Kind.Received, frame.text))
            step = Step.Ready
            val reply = ElmDecoder.decode(command.wire, frame.text)
            ExchangeResult.Replied(Exchange(command, frame.text, reply, command.value(reply), sent, frame.at, interrupted))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            ExchangeResult.LinkLost(e.message ?: "Connection lost")
        } finally {
            // Nothing can be sent any more, so the adapter must not stay occupied.
            if (step == Step.Lost) transport.close()
        }
    }

    private suspend fun send(text: String, kind: WireEvent.Kind, label: String, limit: Duration): Boolean {
        log(WireEvent(start.elapsedNow(), kind, label))
        return withTimeoutOrNull(limit) { transport.write(text.toByteArray(Charsets.US_ASCII)); true } ?: false
    }

    // A blank reply is a leftover prompt and never answers a request.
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
            if (frame.text.isNotBlank()) return frame
            log(WireEvent(frame.at, WireEvent.Kind.Stray, frame.text))
        }
    }

    private companion object { val interruptLimit = 3.seconds }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Command
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

// Who is asking. While both have something waiting, they take turns.
enum class Lane { Discovery, Live }

// One worker per connection. Nothing waiting here carries over to the next connection.
class RequestQueue(private var firstRead: Command<*>? = null) {
    private class Waiter(
        val command: Command<*>,
        val lane: Lane,
        val answer: CancellableContinuation<ExchangeResult<*>>
    )

    private val arrived = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val waiting = linkedSetOf<Waiter>()
    private var started = false
    private var last = Lane.Discovery
    private var ended: ExchangeResult.LinkLost? = null

    suspend fun <T> ask(command: Command<T>, lane: Lane): ExchangeResult<T> {
        val result = suspendCancellableCoroutine<ExchangeResult<*>> { answer ->
            val waiter = Waiter(command, lane, answer)
            val failure = synchronized(lock) {
                if (ended == null) waiting.add(waiter)
                ended
            }
            if (failure != null) {
                answer.resume(failure)
            } else {
                answer.invokeOnCancellation { synchronized(lock) { waiting.remove(waiter) } }
                arrived.trySend(Unit)
            }
        }
        // Exchange derives its value from this exact command. All other outcomes carry no value.
        if (result is ExchangeResult.Replied) check(result.exchange.command === command)
        @Suppress("UNCHECKED_CAST")
        return result as ExchangeResult<T>
    }

    suspend fun serve(lost: Deferred<LinkLoss>, execute: suspend (Command<*>) -> ExchangeResult<*>): LinkLoss {
        synchronized(lock) {
            check(!started) { "This queue already has a worker" }
            started = true
        }
        var running = emptyList<Waiter>()
        try {
            return coroutineScope {
                // Release pending callers even if the current exchange is still finishing.
                val closing = async(start = CoroutineStart.UNDISPATCHED) {
                    val reason = try {
                        lost.await()
                    } catch (_: Exception) {
                        LinkLoss.ClosedByApp
                    }
                    stop(reason).reason
                }
                try {
                    while (!lost.isCompleted) {
                        ensureActive()
                        running = next(lost)
                        if (running.isEmpty()) {
                            arrived.receive()
                            continue
                        }
                        val result = execute(running.first().command)
                        val done = running
                        running = emptyList()
                        done.forEach { it.answer.resume(result) }
                    }
                    closing.await()
                } finally {
                    closing.cancel()
                }
            }
        } finally {
            val failure = stop(LinkLoss.ClosedByApp)
            running.forEach { it.answer.resume(failure) }
        }
    }

    private fun stop(reason: LinkLoss): ExchangeResult.LinkLost {
        val failure = ExchangeResult.LinkLost(reason, "The connection ended first")
        val pending = synchronized(lock) {
            ended?.let { return it }
            ended = failure
            waiting.toList().also { waiting.clear() }
        }
        arrived.trySend(Unit)
        pending.forEach { it.answer.resume(failure) }
        return failure
    }

    // Selection commits a request to the wire. Later cancellation only drops the caller's answer.
    private fun next(lost: Deferred<LinkLoss>): List<Waiter> {
        synchronized(lock) {
            val active = waiting.asSequence().filter { it.answer.isActive }
            // Neither lane can jump over a reset or settings change.
            val reads = active.takeWhile { it.command.shareable }
            while (!lost.isCompleted) {
                // The initial search also serves any readings waiting at startup.
                val initial = firstRead?.let { command -> reads.firstOrNull { it.command === command } }
                val first = initial ?: reads.firstOrNull { it.lane != last } ?: active.firstOrNull() ?: break
                val batch = if (first.command.shareable) {
                    reads.filter { it.command === first.command }.toList()
                } else listOf(first)
                // Cancellation can mark a continuation inactive while its removal waits for the lock.
                if (!first.answer.isActive) continue
                if (lost.isCompleted) break
                firstRead = null
                if (first.command.shareable) last = first.lane
                batch.forEach { waiting.remove(it) }
                return batch
            }
            return emptyList()
        }
    }
}

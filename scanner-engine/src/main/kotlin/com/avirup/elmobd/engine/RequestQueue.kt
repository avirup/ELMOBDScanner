package com.avirup.elmobd.engine

import com.avirup.elmobd.core.ReadCommand
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

// Who is asking. While several have something waiting, they take turns.
enum class Lane { Discovery, Live, Diagnostics }

// One worker per connection. Nothing waiting here carries over to the next connection.
internal class RequestQueue {
    private class Waiter(
        val command: ReadCommand<*>,
        val lane: Lane,
        val answer: CancellableContinuation<ExchangeResult<*>>
    )

    private val arrived = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val waiting = linkedSetOf<Waiter>()
    private var started = false
    private var last = Lane.Discovery
    private var ended: ExchangeResult.LinkLost? = null
    private var exclusive = false

    // Until the block ends, only the Diagnostics lane is served. Everything else waits in its place.
    suspend fun <T> exclusively(block: suspend () -> T): T {
        synchronized(lock) {
            check(!exclusive) { "This queue is already in exclusive use" }
            exclusive = true
        }
        try {
            return block()
        } finally {
            synchronized(lock) { exclusive = false }
            arrived.trySend(Unit)
        }
    }

    suspend fun <T> ask(command: ReadCommand<T>, lane: Lane): ExchangeResult<T> {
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
        return result.forCommand(command)
    }

    suspend fun serve(lost: Deferred<LinkLoss>, startup: suspend () -> Unit = {},
                      execute: suspend (ReadCommand<*>) -> ExchangeResult<*>): LinkLoss {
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
                    if (!lost.isCompleted) startup()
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
            val active = waiting.asSequence().filter { it.answer.isActive && (!exclusive || it.lane == Lane.Diagnostics) }
            while (!lost.isCompleted) {
                val first = active.firstOrNull { it.lane != last } ?: active.firstOrNull() ?: break
                val batch = active.filter { it.command.sharesReply(first.command) }.toList()
                if (!first.answer.isActive) continue
                if (lost.isCompleted) break
                last = first.lane
                batch.forEach { waiting.remove(it) }
                return batch
            }
            return emptyList()
        }
    }
}

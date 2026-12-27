package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Command
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select

// Who is asking. While both have something waiting, they take turns.
enum class Lane { Discovery, Live }

// Decides which request goes next on one connection. A new connection gets a new queue, so nothing that
// waited for the old one is sent by surprise. Each caller decides whether to ask again.
@OptIn(ExperimentalCoroutinesApi::class)
class RequestQueue {
    private class Waiter<T>(val command: Command<T>, val lane: Lane) {
        val answer = CompletableDeferred<ExchangeResult<T>>()

        // Equal requests share one reply, and each reads it in its own way.
        fun finish(result: ExchangeResult<*>) {
            val own: ExchangeResult<T> = when (result) {
                is ExchangeResult.Replied -> {
                    val got = result.exchange
                    ExchangeResult.Replied(Exchange(command, got.raw, got.reply, command.value(got.reply), got.sent, got.received, got.interrupted))
                }
                is ExchangeResult.TimedOut -> result
                is ExchangeResult.LinkLost -> result
                ExchangeResult.OutOfStep -> ExchangeResult.OutOfStep
                ExchangeResult.Restarted -> ExchangeResult.Restarted
            }
            answer.complete(own)
        }
    }

    private val lock = Any()
    // These three are used only under the lock.
    private val waiting = mutableListOf<Waiter<*>>()
    private var last = Lane.Discovery
    private var ended: ExchangeResult.LinkLost? = null
    private val arrived = Channel<Unit>(Channel.CONFLATED)

    // Cancelling the caller removes a request that still waits. One that was sent finishes, because giving it up
    // would cost the connection.
    suspend fun <T> ask(command: Command<T>, lane: Lane): ExchangeResult<T> {
        val own = Waiter(command, lane)
        synchronized(lock) {
            ended?.let { return it }
            waiting += own
        }
        arrived.trySend(Unit)
        try {
            return own.answer.await()
        } finally {
            synchronized(lock) { waiting.remove(own) }
        }
    }

    // Sends requests until the link is lost, and returns why. Call once. Everyone still waiting is told.
    suspend fun serve(lost: Deferred<LinkLoss>, execute: suspend (Command<*>) -> ExchangeResult<*>): LinkLoss {
        var running = emptyList<Waiter<*>>()
        try {
            while (!lost.isCompleted) {
                running = next()
                if (running.isEmpty()) {
                    select {
                        lost.onAwait { }
                        arrived.onReceive { }
                    }
                    continue
                }
                val result = execute(running.first().command)
                running.forEach { it.finish(result) }
            }
            return lost.await()
        } finally {
            val reason = if (lost.isCompleted) lost.getCompleted() else LinkLoss.ClosedByApp
            val end = ExchangeResult.LinkLost(reason, "The connection ended first")
            val left = synchronized(lock) {
                ended = end
                waiting.toList().also { waiting.clear() }
            }
            // A request that already has its answer keeps it.
            (running + left).forEach { it.finish(end) }
        }
    }

    // Everyone who asked for the same thing. The time limit counts too, because the first request to a car
    // may search for its protocol.
    private fun next(): List<Waiter<*>> = synchronized(lock) {
        val first = waiting.firstOrNull { it.lane != last } ?: waiting.firstOrNull() ?: return emptyList()
        last = first.lane
        val same = waiting.filter { it.command.wire == first.command.wire && it.command.timeout == first.command.timeout }
        waiting.removeAll(same)
        same
    }
}

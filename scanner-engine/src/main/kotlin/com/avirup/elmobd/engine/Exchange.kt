package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ObdCommands
import java.io.IOException
import kotlin.time.Duration

// What each ECU said. No answers means that none was heard, not that the car lacks something.
class CarReply(val protocol: Protocol, val answers: List<EcuAnswer<Map<Int, List<Int>>>>)

// One completed request. Times count from the same start as the wire log. "car" is only there once a
// session has decoded the reply.
class Exchange<T> internal constructor(val command: Command<T>, val raw: String, val reply: ElmReply,
                      val sent: Duration, val received: Duration, val interrupted: Boolean,
                      val car: CarReply? = null) {
    val value: T by lazy { command.value(reply) }
    val latency get() = received - sent
    internal fun with(car: CarReply, target: Command<T> = command): Exchange<T> {
        check(target === command || (command === ObdCommands.firstSupportPage && target === ObdCommands.supportPage(0)))
        return Exchange(target, raw, reply, sent, received, interrupted, car)
    }
}

sealed interface ExchangeResult<out T> {
    sealed interface Failure : ExchangeResult<Nothing>
    // The prompt arrived. The reply can still be an error such as NO DATA.
    class Replied<T>(val exchange: Exchange<T>) : ExchangeResult<T>
    // No prompt in time. A late reply could answer the wrong request, so the link is closed.
    data class TimedOut(val command: String, val after: Duration) : Failure
    // "detail" is only for the log.
    data class LinkLost(val reason: LinkLoss, val detail: String) : Failure
    // There is no answer, because the adapter restarted by itself and lost its settings. The link still works.
    data object Restarted : Failure
    // Nothing was sent, because the last search found no readable car. It waits until someone searches again.
    data object NoCar : Failure
}

internal val ExchangeResult<*>.restarted
    get() = this is ExchangeResult.Restarted || (this is ExchangeResult.Replied && exchange.reply.restarted)

internal val ExchangeResult<*>.stopped
    get() = this is ExchangeResult.Replied && exchange.reply.error == AdapterError.Stopped

enum class LinkLoss {
    ClosedByApp,
    // It could not be opened. The adapter is off, out of range or used by another app.
    Unreachable,
    ReleaseTimeout,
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

// A diagnostic callback cannot abandon a sent command or stop later logging.
internal fun ((WireEvent) -> Unit).record(event: WireEvent) {
    try {
        invoke(event)
    } catch (_: Exception) {
        // Best effort.
    }
}

internal fun <T> ExchangeResult<*>.forCommand(command: Command<T>): ExchangeResult<T> {
    // Exchange derives its value from this exact command. All other outcomes carry no value.
    if (this is ExchangeResult.Replied) check(exchange.command === command)
    @Suppress("UNCHECKED_CAST")
    return this as ExchangeResult<T>
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterCommands
import com.avirup.elmobd.core.Command
import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.ObdCommands
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

enum class Verdict { Yes, No, Unclear, NotTested }
data class Finding(val question: String, val verdict: Verdict, val detail: String)
data class CheckReport(val findings: List<Finding>, val log: List<WireEvent>, val running: Boolean, val status: String)

// Step 1 of the rebuild. Answers the questions that the design depends on, on a real adapter.
// It asks for no VIN and no calibration, so its log can be shared.
class AdapterCheck(private val transports: TransportFactory, private val time: TimeSource,
                   private val progress: (CheckReport) -> Unit = {}) {
    private class Halt(message: String) : Exception(message)

    private val findings = mutableListOf<Finding>()
    private val log = mutableListOf<WireEvent>()
    private val began = time.markNow()
    private var status = "Starting"
    private var executor: CommandExecutor? = null
    private var identity: Firmware? = null
    private var replacements = 0

    suspend fun run(): CheckReport = coroutineScope {
        val end = try {
            check(this)
            "Finished"
        } catch (e: Halt) {
            note(e.message.orEmpty())
            "Stopped early · ${e.message}"
        } finally {
            executor?.close()
            // Ends the reader of the last connection.
            coroutineContext.cancelChildren()
        }
        status = end
        report(false).also(progress)
    }

    private suspend fun check(scope: CoroutineScope) {
        val opened = connect(scope) ?: throw Halt("No connection. Check power and pairing, and close other scanner apps")
        found("Connects over Bluetooth", Verdict.Yes, opened.text())

        status = "Reading the adapter's identity"
        val before = ask(scope, AdapterCommands.identify)
        found("Identifies itself before a reset", before?.value != null, before?.value?.text ?: describe(before))
        val reset = ask(scope, AdapterCommands.reset)
        found("Resets", reset?.reply?.hasBanner == true, if (reset == null) "No reply" else "${reset.value?.text ?: describe(reset)} · ${reset.latency.text()}")
        identity = ask(scope, AdapterCommands.identify)?.value ?: before?.value

        status = "Trying the settings"
        val refused = listOf(AdapterCommands.echoOff, AdapterCommands.lineFeedsOff, AdapterCommands.spacesOff, AdapterCommands.headersOn)
            .filter { ask(scope, it)?.value != true }
        found("Accepts settings before the car is found", refused.isEmpty(),
            if (refused.isEmpty()) "Echo, line feeds and spaces off, headers on" else "Refused ${refused.joinToString()}")

        status = "Repeating the identity request"
        val known = identity
        val times = mutableListOf<Duration>()
        var same = 0
        repeat(REPEATS) {
            val again = ask(scope, AdapterCommands.identify)
            if (again != null) {
                times += again.latency
                if (known != null && again.value == known && !again.reply.echoed) same++
            }
        }
        times.sort()
        found("Gives the same identity every time", known != null && same == REPEATS, "$same of $REPEATS" +
            (times.getOrNull(times.size / 2)?.let { " · middle ${it.text()} · slowest ${times.last().text()}" } ?: ""))

        status = "Reading optional information"
        val volts = ask(scope, AdapterCommands.voltage)
        found("Reports supply voltage", volts?.value != null, volts?.value?.let { "$it V" } ?: describe(volts))
        for ((question, command) in listOf("Reports the ignition input" to AdapterCommands.ignition,
            "Has a description" to AdapterCommands.description, "Has an STN chip" to AdapterCommands.stnIdentity)) {
            val answer = ask(scope, command)
            found(question, answer?.value != null, answer?.value ?: describe(answer))
        }

        status = "Trying a protocol hint"
        val hinted = ask(scope, AdapterCommands.protocolHint('6'))
        val chosen = ask(scope, AdapterCommands.protocol)
        found("Accepts a protocol hint", hinted?.value == true && chosen?.value == '6',
            "Asked for 6 · ${describe(hinted)} · now ${describe(chosen)}")

        car(scope)
        interrupt(scope)
        reconnect(scope)
    }

    private suspend fun car(scope: CoroutineScope) {
        val skipped = listOf("Answers quickly once the protocol is known", "Finds the car faster with a hint")
        status = "Looking for the car. This can take 30 seconds"
        // The hint may have been right by luck, so the search starts again without it.
        ask(scope, AdapterCommands.automaticProtocol)
        val search = ask(scope, ObdCommands.firstSupportPage)
        val answered = search != null && search.reply.error == null && search.reply.lines.isNotEmpty()
        val protocol = if (answered) ask(scope, AdapterCommands.protocol)?.value else null
        found("Finds a car", if (answered) Verdict.Yes else Verdict.NotTested, if (answered)
            "Protocol ${protocol ?: "unknown"} · ${search!!.latency.text()} · ${search.reply.lines.size} lines, not decoded yet"
            else "${describe(search)}. Switch the ignition on and run the check again")
        if (!answered || protocol == null || protocol !in '1'..'9')
            return skipped.forEach { found(it, Verdict.NotTested, "Needs a car and a known protocol") }

        val again = ask(scope, ObdCommands.firstSupportPage)
        val good = again != null && again.reply.error == null
        found(skipped[0], good, if (good) again!!.latency.text() else describe(again))
        ask(scope, AdapterCommands.protocolHint(protocol))
        val quick = ask(scope, ObdCommands.firstSupportPage)
        found(skipped[1], when {
            quick == null || quick.reply.error != null -> Verdict.No
            quick.latency < search!!.latency -> Verdict.Yes
            else -> Verdict.Unclear
        }, if (quick == null) "No reply" else "${describe(quick)} · ${quick.latency.text()} instead of ${search!!.latency.text()}")
    }

    // Decides whether a lost prompt can be repaired, or always needs a new connection.
    private suspend fun interrupt(scope: CoroutineScope) {
        val question = "Stays in step after an interrupted request"
        status = "Interrupting a request"
        val known = identity ?: return found(question, Verdict.NotTested, "Needs a known identity")
        var tried = 0
        var kept = 0
        val delays = mutableListOf<Duration>()
        repeat(ROUNDS) {
            ask(scope, AdapterCommands.automaticProtocol)
            val stopped = ask(scope, ObdCommands.firstSupportPage) { executeInterrupted(it, INTERRUPT_AFTER) }
            if (stopped != null && !stopped.interrupted) return@repeat
            tried++
            if (stopped == null) return@repeat
            delays += stopped.latency - INTERRUPT_AFTER
            // A late reply would appear here in place of the identity.
            if ((1..2).all { ask(scope, AdapterCommands.identify)?.value == known }) kept++
        }
        found(question, when {
            tried == 0 -> Verdict.Unclear
            kept == tried -> Verdict.Yes
            else -> Verdict.No
        }, if (tried == 0) "The adapter answered before it could be interrupted"
            else "$kept of $tried" + (delays.maxOrNull()?.let { " · prompt within ${it.text()}" } ?: ""))
    }

    private suspend fun reconnect(scope: CoroutineScope) {
        status = "Connecting again"
        executor?.close()
        delay(1.seconds)
        val opened = connect(scope)
        val answer = if (opened == null) null else ask(scope, AdapterCommands.identify)
        found("Reconnects without a reset", answer?.value != null && answer.value == identity,
            if (opened == null) "Could not reconnect" else "${opened.text()} · ${answer?.value?.text ?: describe(answer)}")
        found("Keeps its settings after a reconnect", when {
            answer == null -> Verdict.NotTested
            answer.reply.echoed -> Verdict.No
            else -> Verdict.Yes
        }, if (answer == null) "No reply" else if (answer.reply.echoed) "Echo is on again" else "Echo is still off")
    }

    // Null when the connection could not be opened.
    private suspend fun connect(scope: CoroutineScope): Duration? {
        executor = null
        status = "Connecting"
        progress(report(true))
        val transport = transports.create()
        val from = began.elapsedNow()
        val opened = try {
            withTimeoutOrNull(CONNECT_LIMIT) { transport.open(); true } ?: false
        } catch (e: IOException) {
            note(e.message ?: "Could not connect")
            false
        }
        if (!opened) {
            transport.close()
            note("Not connected")
            return null
        }
        val took = began.elapsedNow() - from
        note("Connected after ${took.text()}")
        executor = CommandExecutor(transport, scope, time) { e -> log += WireEvent(from + took + e.at, e.kind, e.text) }.also { it.start() }
        return took
    }

    // Null when no usable prompt came back. The connection is then replaced, as in normal use.
    private suspend fun <T> ask(scope: CoroutineScope, command: Command<T>,
                                how: suspend CommandExecutor.(Command<T>) -> ExchangeResult<T> = { execute(it) }): Exchange<T>? {
        progress(report(true))
        val link = executor ?: throw Halt("Connection lost")
        var result = link.how(command)
        // Some adapters print their start-up text twice after a reset.
        if (result is ExchangeResult.Restarted) result = link.how(command)
        if (result is ExchangeResult.Replied) {
            val exchange = result.exchange
            val expected = command === AdapterCommands.reset || command === AdapterCommands.identify
            if (exchange.reply.hasBanner && !expected) throw Halt("The adapter restarted by itself. Check its power")
            return exchange
        }
        note(when (result) {
            is ExchangeResult.TimedOut -> "${result.command} had no prompt after ${result.after.text()}"
            is ExchangeResult.LinkLost -> result.detail
            else -> "Out of step"
        })
        executor?.close()
        if (++replacements > 3) throw Halt("The connection failed too often")
        delay(1.seconds)
        connect(scope) ?: throw Halt("The connection could not be replaced")
        return null
    }

    private fun describe(e: Exchange<*>?) = when {
        e == null -> "No reply"
        e.reply.error != null -> e.reply.error.toString()
        else -> e.reply.lines.joinToString(" ").ifEmpty { "Empty reply" }
    }
    private fun found(question: String, yes: Boolean, detail: String) = found(question, if (yes) Verdict.Yes else Verdict.No, detail)
    private fun found(question: String, verdict: Verdict, detail: String) {
        findings += Finding(question, verdict, detail)
        progress(report(true))
    }
    private fun note(text: String) { log += WireEvent(began.elapsedNow(), WireEvent.Kind.Note, text) }
    private fun report(running: Boolean) = CheckReport(findings.toList(), log.toList(), running, status)
    private fun Duration.text() = "$inWholeMilliseconds ms"

    private companion object {
        const val REPEATS = 20
        const val ROUNDS = 3
        val INTERRUPT_AFTER = 150.milliseconds
        val CONNECT_LIMIT = 15.seconds
    }
}

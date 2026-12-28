package com.avirup.elmobd.engine

import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// An ELM327 as its data sheet describes it, with faults that can be switched on.
// It proves the app's logic. Only a real adapter proves the adapter.
class SimulatedAdapter(private val scope: CoroutineScope) {
    class Answer(val text: String, val after: Duration = 20.milliseconds)

    var banner = "ELM327 v1.5"
    var car = true
    // A fault from before the connection. Only ATFE ends it.
    var canBlocked = false
    val addressed = mutableMapOf<Pair<String, String>, Answer>()
    var replies = mutableMapOf<String, Answer>()
    // Commands that never get a prompt.
    val silent = mutableSetOf<String>()
    var ignoresInterrupt = false
    // A cheap copy that prints the abandoned reply after its prompt.
    var lateReply: String? = null
    var refusesConnections = 0
    var losesSettings = false

    val received = mutableListOf<String>()
    var connections = 0
    // Transports that were created and not closed yet.
    var occupied = 0
        private set
    // Never finishes connecting.
    var unreachable = false
    var echo = true
    private var hint: Char? = null
    private var searched = false
    private var wire: Channel<ByteArray>? = null

    // Text that nobody asked for.
    fun says(text: String) { wire?.trySend(text.toByteArray(Charsets.ISO_8859_1)) }
    fun unplug() { wire?.close() }

    fun transport(): Transport = object : Transport {
        private val incoming = Channel<ByteArray>(Channel.UNLIMITED).also { wire = it }
        private var header = ""
        private val line = StringBuilder()
        private var working: Job? = null

        private var closed = false
        init { occupied++ }

        override suspend fun open() {
            delay(if (unreachable) 1000.seconds else 300.milliseconds)
            if (refusesConnections > 0) { refusesConnections--; throw IOException("Refused") }
            connections++
            if (losesSettings) echo = true
        }

        override suspend fun write(bytes: ByteArray) {
            for (c in String(bytes, Charsets.US_ASCII)) {
                if (working?.isActive == true) {
                    if (ignoresInterrupt) continue
                    working?.cancel()
                    send("STOPPED\r\r>")
                    lateReply?.let { late -> scope.launch { delay(5.milliseconds); send("$late\r\r>") } }
                    continue
                }
                if (c != '\r') { line.append(c); continue }
                val command = line.toString().filterNot { it == ' ' }.uppercase()
                line.clear()
                received += command
                working = scope.launch {
                    if (echo) send("$command\r")
                    if (command in silent) delay(1000.seconds)
                    val answer = addressed[header to command] ?: replies[command] ?: standard(command)
                    if (command == "ATZ") header = ""
                    if (command.startsWith("ATSH") && answer.text == "OK") header = command
                    delay(answer.after)
                    send("${answer.text}\r\r>")
                }
            }
        }

        private fun send(text: String) { incoming.trySend(text.toByteArray(Charsets.ISO_8859_1)) }
        override suspend fun read() = incoming.receiveCatching().getOrNull()
        override fun close() {
            if (!closed) { closed = true; occupied-- }
            incoming.close(); working?.cancel()
        }
    }

    private fun standard(command: String): Answer = when {
        command == "ATZ" -> { echo = true; hint = null; searched = false; Answer("\r\r$banner", 900.milliseconds) }
        command == "ATI" -> Answer(banner)
        command == "ATE0" -> { echo = false; Answer("OK") }
        command == "AT@1" -> Answer("OBDII to RS232 Interpreter")
        command == "ATRV" -> Answer("12.4V")
        command == "ATIGN" -> Answer("ON")
        command == "STI" -> Answer("?")
        command == "ATDPN" -> Answer(if (searched) "A6" else "A${hint ?: 0}")
        command.startsWith("ATSP") || command.startsWith("ATTPA") -> { hint = command.last().takeIf { it != '0' }; searched = false; Answer("OK") }
        command == "ATFE" -> { canBlocked = false; Answer("OK") }
        command.startsWith("AT") -> Answer("OK")
        command == "0100" && (!car || canBlocked) -> Answer("SEARCHING...\rUNABLE TO CONNECT", 12.seconds)
        command == "0100" -> {
            val first = !searched
            searched = true
            if (first) Answer("SEARCHING...\r7E8064100BE3EB813", if (hint == '6') 400.milliseconds else 2.seconds)
            else Answer("7E8064100BE3EB813", 120.milliseconds)
        }
        else -> Answer("NO DATA")
    }
}

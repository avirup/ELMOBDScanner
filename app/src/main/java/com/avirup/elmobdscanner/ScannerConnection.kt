package com.avirup.elmobdscanner

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.os.SystemClock
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * One Bluetooth connection to the adapter, from opening it to closing it.
 *
 * How it is used:
 *   1. [open] connects and asks the adapter who it is.
 *   2. [acquire] lends the adapter to one part of the app, which receives a [Lease].
 *   3. [Lease.exchange] sends a command and waits for the reply.
 *   4. [Lease.release] gives the adapter back so another part can use it.
 *   5. [close], or any failure, ends the connection for good.
 *
 * A connection is never reused. Every attempt, including a reconnect during a trip, creates a
 * new ScannerConnection, so nothing left over from the old link can leak into the new one.
 *
 * Several threads work here at once: one connects, one listens for replies, one sends commands,
 * and timers watch for deadlines. They share the variables below, so each change to those is
 * made while holding [lock]. The lock is never held during slow Bluetooth work (connect, read,
 * write or close), because every other thread would then have to wait for it too.
 *
 * Closing the socket is also how a stuck thread is freed. A thread blocked in connect, read or
 * write gets an IOException as soon as another thread closes the socket.
 */
// MissingPermission: Android Studio wants a permission check before each Bluetooth call. Here,
// refused access is handled by catching SecurityException instead.
@SuppressLint("MissingPermission")
internal class ScannerConnection(device: BluetoothDevice, recovering: Boolean) : Closeable {
    /**
     * Where this connection is in its life. The usual path is
     * DISCONNECTED -> CONNECTING -> CONNECTED -> READY -> CLOSING -> DISCONNECTED or FAILED.
     *
     * - DISCONNECTED: not opened yet, or closed on purpose.
     * - CONNECTING: waiting for Bluetooth to connect.
     * - CONNECTED: the link is up, but the adapter has not said who it is yet.
     * - READY: identified and free to be lent out.
     * - RECOVERING: the starting state, instead of DISCONNECTED, when reconnecting during a trip.
     * - CLOSING: being shut down.
     * - FAILED: closed because something went wrong.
     */
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, READY, RECOVERING, CLOSING, FAILED }

    // A companion object holds things shared by every ScannerConnection, not one copy for each.
    companion object {
        // The standard Bluetooth ID for "Serial Port Profile": a plain two-way stream of text,
        // as if the phone and adapter were joined by a cable.
        private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        // Numbers the connections 1, 2, 3... AtomicLong stays correct if two threads use it at once.
        private val ids = AtomicLong()
        // Two threads that only run timers. A cancelled timer is dropped from the queue at once,
        // because every command sets one and nearly all are cancelled when the reply arrives.
        private val timers = ScheduledThreadPoolExecutor(2) { r -> Thread(r, "ELM-deadline") }
            .apply { removeOnCancelPolicy = true }
    }

    // The Bluetooth link itself. This line only prepares it. open() does the connecting.
    private val socket = device.createRfcommSocketToServiceRecord(spp)
    private val id = ids.incrementAndGet()
    // Holds no data. Threads take turns by "holding" it, as with the key to a single room.
    private val lock = Any()
    // Remembers which adapter settings have been changed, so they can be put back.
    private val settings = ScannerSettings()

    // Shared between threads. Only read or change these inside synchronized(lock) { ... }.
    // The ? after a type means "or null", which is Kotlin for "nothing here".
    private var sequence = 0L                  // number of the latest command
    private var pending: PromptSlot? = null    // the command waiting for a reply, if any
    private var owner: Lease? = null           // who has the adapter now, if anyone
    private var state = if (recovering) State.RECOVERING else State.DISCONNECTED
    private var failure: ((String) -> Unit)? = null    // what to call if the connection fails

    /**
     * Connects, starts listening, and asks the adapter to identify itself.
     *
     * Returns immediately, long before the connection is ready. The caller passes in three
     * functions, and the matching one is called later when there is news:
     * - [connected]: Bluetooth is connected.
     * - [identified]: the adapter answered ATI and is ready for use.
     * - [failed]: the connection ended because of a problem, with a message for the driver. This
     *   can also happen much later, for example when the adapter is unplugged.
     *
     * They are called from background threads, so the caller must switch to the main thread
     * before touching the screen. ConnectionController does this.
     */
    fun open(connected: () -> Unit, identified: (ScannerExchange) -> Unit, failed: (String) -> Unit) {
        synchronized(lock) {
            check(state == State.DISCONNECTED || state == State.RECOVERING)
            state = State.CONNECTING
            failure = failed
        }
        // Everything in this block runs on a new thread, so open() returns without waiting for it.
        thread(name = "ELM-connect-$id") {
            // connect() can hang. After 15 seconds this closes the socket, which frees it.
            val timer = timers.schedule({
                terminate("Connection timed out. Check power and close other scanner apps.", connecting = true)
            }, 15, TimeUnit.SECONDS)
            try {
                // Blocks: this thread stops here until Bluetooth connects or fails.
                socket.connect()
                // Buffered means bytes are fetched in batches, so reading one at a time is cheap.
                val input = socket.inputStream.buffered()
                // The adapter now belongs to this thread, until it has identified itself.
                val lease = synchronized(lock) {
                    // Cancelled or timed out just as it connected. Leave quietly.
                    if (state != State.CONNECTING) return@thread
                    state = State.CONNECTED
                    Lease(ScannerOwner.IDENTIFICATION).also { owner = it }
                }
                timer.cancel(false)
                connected()
                // The listener. It runs for as long as the connection lasts, collecting letters
                // until a '>' arrives, then hands over the text and starts again.
                thread(name = "ELM-reader-$id") {
                    try {
                        val buffer = StringBuilder()
                        while (true) {
                            // Blocks until the next letter arrives. -1 means the link has ended.
                            // A real reply is far below 8192 letters, so more than that without a
                            // prompt means something is wrong.
                            val byte = input.read()
                            if (byte < 0 || buffer.length >= 8192) throw IOException()
                            if (byte == '>'.code) {
                                val now = SystemClock.elapsedRealtime()
                                // The ?. means "only if not null". Text that arrives when no
                                // command is waiting is thrown away.
                                synchronized(lock) { pending?.receive(buffer.toString(), now) }
                                buffer.clear()
                            } else buffer.append(byte.toChar())
                        }
                    } catch (_: IOException) {
                        terminate("Bluetooth connection lost.")
                    } catch (_: SecurityException) {
                        terminate("Bluetooth access lost. Check Nearby devices permission.")
                    }
                }
                // Back on the connecting thread. ATI means "adapter, identify yourself". This waits
                // here while the listener thread above collects the reply.
                val identity = lease.exchange("ATI", 5_000)
                synchronized(lock) {
                    // The connection was closed in the meantime.
                    if (owner !== lease) return@thread
                    owner = null
                    state = State.READY
                }
                identified(identity)
            } catch (e: IOException) {
                terminate(e.message ?: "SPP connection failed. Check pairing and scanner power.")
            } catch (_: SecurityException) {
                terminate("Bluetooth access lost. Check Nearby devices permission.")
            } finally {
                // "finally" runs however the block above ended, so the timer never outlives it.
                timer.cancel(false)
            }
        }
    }

    fun acquire(client: ScannerOwner): Lease? = synchronized(lock) {
        if (state != State.READY || owner != null || client == ScannerOwner.IDENTIFICATION) null
        else Lease(client).also { owner = it }
    }

    inner class Lease internal constructor(private val client: ScannerOwner) {
        private var used = false

        fun exchange(command: String, timeoutMs: Long): ScannerExchange {
            require(timeoutMs > 0 && command.isNotBlank() && '\r' !in command && '\n' !in command)
            val slot = synchronized(lock) {
                if (owner !== this || pending != null) throw IOException("Scanner unavailable or busy")
                used = true
                PromptSlot(id, ++sequence, client, command, SystemClock.elapsedRealtime(), timeoutMs)
                    .also { pending = it }
            }
            val timeout = "$command timed out. Reconnect to retry."
            // Covers blocked writes too. A timer for a completed request cannot close its successor.
            val timer = timers.schedule({
                terminate(timeout, slot, deadline = true)
            }, (slot.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            try {
                socket.outputStream.apply {
                    write("$command\r".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                slot.writeFinished = true
                val remaining = slot.deadlineMs - SystemClock.elapsedRealtime()
                val reply = slot.result.get(remaining.coerceAtLeast(0), TimeUnit.MILLISECONDS)
                synchronized(lock) {
                    if (owner !== this) throw IOException("Scanner disconnected")
                    settings.observe(command, reply.raw)
                    pending = null
                }
                return reply
            } catch (e: Exception) {
                val error = when (e) {
                    is TimeoutException -> IOException(timeout, e)
                    is ExecutionException -> IOException(e.cause?.message, e.cause)
                    is SecurityException -> IOException("Bluetooth access lost. Check Nearby devices permission.", e)
                    is IOException -> e
                    else -> IOException("Scanner exchange interrupted", e)
                }
                terminate(error.message ?: "Scanner disconnected", slot)
                throw error
            } finally {
                timer.cancel(false)
            }
        }

        fun configure(strategy: Strategy, ecu: String) =
            settings.configure(strategy, ecu) { exchange(it, 4_000).raw }

        // A trip/test must restore its settings before another client can acquire.
        // Preview keeps the current strategy between ticks. A lease abandoned before
        // starting the foreground service has done no I/O and needs no restoration.
        fun release() {
            val restore = synchronized(lock) {
                if (owner !== this || pending != null) return
                used && (client == ScannerOwner.RECORDING || client == ScannerOwner.DIAGNOSTICS)
            }
            if (restore) try {
                settings.restore { exchange(it, 4_000).raw }
            } catch (e: IOException) {
                terminate(e.message ?: "Adapter restore failed. Reconnect.")
                throw e
            }
            synchronized(lock) {
                if (owner !== this || pending != null) return
                if (client == ScannerOwner.DISCOVERY) settings.discovered()
                owner = null
            }
        }
    }

    override fun close() = terminate(null)

    private fun terminate(reason: String?, expected: PromptSlot? = null, connecting: Boolean = false, deadline: Boolean = false) {
        val notify = synchronized(lock) {
            if (connecting && state != State.CONNECTING) return
            if (expected != null && pending !== expected) return
            if (deadline && expected?.writeFinished == true && expected.result.isDone) return
            if (state == State.CLOSING || state == State.FAILED || state == State.DISCONNECTED) return
            state = State.CLOSING
            owner = null
            pending?.fail(reason ?: "Disconnected")
            pending = null
            failure.also { failure = null }
        }
        runCatching { socket.close() }
        synchronized(lock) { state = if (reason == null) State.DISCONNECTED else State.FAILED }
        if (reason != null) notify?.invoke(reason)
    }
}

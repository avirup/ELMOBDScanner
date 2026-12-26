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

    /**
     * Tries to borrow the adapter for [client]. Returns a [Lease], or null if the adapter is not
     * ready or someone else has it. It never waits: the caller must cope with a "no".
     *
     * Checking that the adapter is free and marking it as taken happen under one lock. Two parts
     * asking at the same moment therefore cannot both be told yes.
     */
    fun acquire(client: ScannerOwner): Lease? = synchronized(lock) {
        if (state != State.READY || owner != null || client == ScannerOwner.IDENTIFICATION) null
        else Lease(client).also { owner = it }
    }

    /**
     * Permission to use the adapter, like a borrowed key. Commands can only be sent through a
     * lease, so code that has not borrowed the adapter has no way to send one.
     *
     * Live preview borrows and returns the adapter for every command. A trip or test keeps the
     * same lease until it ends, unless the connection is lost.
     *
     * "inner" means each lease belongs to one ScannerConnection and can use its private
     * variables, such as pending and socket.
     */
    inner class Lease internal constructor(private val client: ScannerOwner) {
        // True once a command has been sent, so release() knows if there is anything to undo.
        private var used = false

        /**
         * Sends [command] and waits for the reply. The calling thread is blocked for up to
         * [timeoutMs], so never call this from the main thread.
         *
         * Returns whatever the adapter said, including "NO DATA". Throws an IOException if this
         * lease is no longer valid or another command is running. Also throws one if the command
         * fails or times out, and in that case the whole connection has been closed too.
         */
        fun exchange(command: String, timeoutMs: Long): ScannerExchange {
            // A line break would end the command early and make the rest a second command.
            require(timeoutMs > 0 && command.isNotBlank() && '\r' !in command && '\n' !in command)
            // Step 1: check it is our turn, and reserve the only slot. "!==" asks whether these
            // are two different objects, so an old lease fails here even if it looks the same.
            val slot = synchronized(lock) {
                if (owner !== this || pending != null) throw IOException("Scanner unavailable or busy")
                used = true
                PromptSlot(id, ++sequence, client, command, SystemClock.elapsedRealtime(), timeoutMs)
                    .also { pending = it }
            }
            val timeout = "$command timed out. Reconnect to retry."
            // Step 2: start the deadline before writing, because writing can get stuck as well.
            // The timer remembers this slot. A timer for a completed request cannot close its successor.
            val timer = timers.schedule({
                terminate(timeout, slot, deadline = true)
            }, (slot.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            try {
                // Step 3: send the text. "\r" is the Enter key, and tells the adapter to act on it.
                socket.outputStream.apply {
                    write("$command\r".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                slot.writeFinished = true
                // Step 4: wait at the slot. The listener thread in open() fills it when '>' arrives.
                val remaining = slot.deadlineMs - SystemClock.elapsedRealtime()
                val reply = slot.result.get(remaining.coerceAtLeast(0), TimeUnit.MILLISECONDS)
                // Step 5: make sure the connection survived, note any setting this command changed,
                // and empty the slot so the next command can go.
                synchronized(lock) {
                    if (owner !== this) throw IOException("Scanner disconnected")
                    settings.observe(command, reply.raw)
                    pending = null
                }
                return reply
            } catch (e: Exception) {
                // Turn every kind of failure into an IOException, so callers handle only one kind.
                val error = when (e) {
                    is TimeoutException -> IOException(timeout, e)
                    is ExecutionException -> IOException(e.cause?.message, e.cause)
                    is SecurityException -> IOException("Bluetooth access lost. Check Nearby devices permission.", e)
                    is IOException -> e
                    else -> IOException("Scanner exchange interrupted", e)
                }
                // We no longer know what the adapter will say next, so do not reuse this link.
                terminate(error.message ?: "Scanner disconnected", slot)
                throw error
            } finally {
                timer.cancel(false)
            }
        }

        /**
         * Switches the adapter to the settings a way of asking needs, for example for grouped
         * requests. ScannerSettings decides which commands to send, and sends them through
         * [exchange] like any others.
         */
        fun configure(strategy: Strategy, ecu: String) =
            settings.configure(strategy, ecu) { exchange(it, 4_000).raw }

        /**
         * Gives the adapter back. Does nothing if the lease has already ended.
         *
         * A trip or test first puts the adapter's settings back, so the next user never inherits
         * them. Live preview skips this, because it returns the adapter after every command and
         * will want the same settings again a moment later. A lease that never sent a command,
         * for example because the recording service failed to start, has nothing to put back.
         */
        fun release() {
            val restore = synchronized(lock) {
                if (owner !== this || pending != null) return
                used && (client == ScannerOwner.RECORDING || client == ScannerOwner.DIAGNOSTICS)
            }
            // This talks to the adapter, so it must happen outside the lock. The lease is still
            // ours meanwhile, so nobody else can borrow the adapter half way through.
            if (restore) try {
                settings.restore { exchange(it, 4_000).raw }
            } catch (e: IOException) {
                // Unknown settings could spoil later readings. Start again with a new connection.
                terminate(e.message ?: "Adapter restore failed. Reconnect.")
                throw e
            }
            synchronized(lock) {
                if (owner !== this || pending != null) return
                // Discovery leaves the adapter set up for this car. Remember that as "normal".
                if (client == ScannerOwner.DISCOVERY) settings.discovered()
                owner = null
            }
        }
    }

    /** Closes the connection on purpose. No reason is given, so [open]'s "failed" is not called. */
    override fun close() = terminate(null)

    /**
     * The only way a connection ends, whatever the cause. Several threads may call this at nearly
     * the same moment, for example the listener and a timer when the adapter is unplugged. The
     * first one does the work and the rest return without doing anything.
     *
     * - [reason]: a message for the driver, or null when closing on purpose.
     * - [expected]: "only if this command is still the one waiting". Stops an old timer or error
     *   from closing the connection during a later command.
     * - [connecting]: the call comes from the 15 second connection timer.
     * - [deadline]: the call comes from a command's deadline timer.
     */
    private fun terminate(reason: String?, expected: PromptSlot? = null, connecting: Boolean = false, deadline: Boolean = false) {
        val notify = synchronized(lock) {
            // Bluetooth connected just before the connection timer fired.
            if (connecting && state != State.CONNECTING) return
            // That command has already finished, so this call is out of date.
            if (expected != null && pending !== expected) return
            // The reply arrived just before the deadline, and the sender is about to collect it.
            if (deadline && expected?.writeFinished == true && expected.result.isDone) return
            // Someone else got here first.
            if (state == State.CLOSING || state == State.FAILED || state == State.DISCONNECTED) return
            state = State.CLOSING
            // From here every existing lease is invalid, and a waiting sender wakes with an error.
            owner = null
            pending?.fail(reason ?: "Disconnected")
            pending = null
            // Take the callback out, so it can be called once at most.
            failure.also { failure = null }
        }
        // Closing can be slow, so it is outside the lock. runCatching ignores an error here, since
        // the connection is finished either way. This also frees threads stuck in read or write.
        runCatching { socket.close() }
        synchronized(lock) { state = if (reason == null) State.DISCONNECTED else State.FAILED }
        if (reason != null) notify?.invoke(reason)
    }
}

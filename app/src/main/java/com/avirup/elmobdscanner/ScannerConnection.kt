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

// A fresh instance for every physical attempt, including reconnects. Never hold the
// state lock across connect/read/write/close. Closing RFCOMM cancels blocked I/O.
@SuppressLint("MissingPermission")
internal class ScannerConnection(device: BluetoothDevice, recovering: Boolean) : Closeable {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, READY, RECOVERING, CLOSING, FAILED }

    companion object {
        private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val ids = AtomicLong()
        private val timers = ScheduledThreadPoolExecutor(2) { r -> Thread(r, "ELM-deadline") }
            .apply { removeOnCancelPolicy = true }
    }

    private val socket = device.createRfcommSocketToServiceRecord(spp)
    private val id = ids.incrementAndGet()
    private val lock = Any()
    private val settings = ScannerSettings()
    private var sequence = 0L
    private var pending: PromptSlot? = null
    private var owner: Lease? = null
    private var state = if (recovering) State.RECOVERING else State.DISCONNECTED
    private var failure: ((String) -> Unit)? = null

    fun open(connected: () -> Unit, identified: (ScannerExchange) -> Unit, failed: (String) -> Unit) {
        synchronized(lock) {
            check(state == State.DISCONNECTED || state == State.RECOVERING)
            state = State.CONNECTING
            failure = failed
        }
        thread(name = "ELM-connect-$id") {
            val timer = timers.schedule({
                terminate("Connection timed out. Check power and close other scanner apps.", connecting = true)
            }, 15, TimeUnit.SECONDS)
            try {
                socket.connect()
                val input = socket.inputStream.buffered()
                val lease = synchronized(lock) {
                    if (state != State.CONNECTING) return@thread
                    state = State.CONNECTED
                    Lease(ScannerOwner.IDENTIFICATION).also { owner = it }
                }
                timer.cancel(false)
                connected()
                thread(name = "ELM-reader-$id") {
                    try {
                        val buffer = StringBuilder()
                        while (true) {
                            val byte = input.read()
                            if (byte < 0 || buffer.length >= 8192) throw IOException()
                            if (byte == '>'.code) {
                                val now = SystemClock.elapsedRealtime()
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
                val identity = lease.exchange("ATI", 5_000)
                synchronized(lock) {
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
                    is TimeoutException -> ScannerTimeout(command, timeout)
                    is ExecutionException -> e.cause as? ScannerTimeout ?: IOException(e.cause?.message, e.cause)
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
            if (deadline && reason != null) pending?.expire(reason) else pending?.fail(reason ?: "Disconnected")
            pending = null
            failure.also { failure = null }
        }
        runCatching { socket.close() }
        synchronized(lock) { state = if (reason == null) State.DISCONNECTED else State.FAILED }
        if (reason != null) notify?.invoke(reason)
    }
}

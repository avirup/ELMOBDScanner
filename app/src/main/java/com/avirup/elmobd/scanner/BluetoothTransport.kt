package com.avirup.elmobd.scanner

import android.annotation.SuppressLint
import android.bluetooth.BluetoothSocket
import com.avirup.elmobd.engine.Transport
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex

// Bluetooth Classic serial port. Android's socket calls ignore cancellation and interrupts.
// Closing the socket is the only way to end one, so that is what cancelling does.
@SuppressLint("MissingPermission")
class BluetoothTransport(private val adapter: PairedAdapter) : Transport {
    private val lock = Any()
    private var socket: BluetoothSocket? = null
    private var closed = false
    private var started = false
    @Volatile private var released: CompletableDeferred<Unit>? = null

    override suspend fun open() {
        synchronized(lock) {
            if (closed) throw IOException("Connection closed")
            if (started) throw IOException("Already opened")
            started = true
        }
        // Waiting for the previous socket counts against the caller's connection timeout.
        socketSlot.lock()
        released = CompletableDeferred()
        blocking {
            var published = false
            try {
                val fresh = adapter.device.createRfcommSocketToServiceRecord(SERIAL_PORT)
                synchronized(lock) {
                    if (!closed) {
                        socket = fresh
                        published = true
                    }
                }
                if (!published) {
                    fresh.close()
                    throw IOException("Connection closed")
                }
                fresh.connect()
            } catch (failure: Exception) {
                close()
                throw failure
            } finally {
                // Once published, only the worker closing the socket releases the slot.
                if (!published) releaseSlot()
            }
        }
    }

    override suspend fun write(bytes: ByteArray) = blocking {
        current().outputStream.run { write(bytes); flush() }
    }

    override suspend fun read(): ByteArray? = blocking {
        val buffer = ByteArray(1024)
        val count = current().inputStream.read(buffer)
        if (count < 0) null else buffer.copyOf(count)
    }

    override fun close() {
        val old = synchronized(lock) { closed = true; socket.also { socket = null } }
        // Never under the lock or on the caller's thread, which may be the screen's.
        // Closing can wait for a call that is still running.
        if (old != null) io.execute {
            try {
                runCatching { old.close() }
            } finally {
                releaseSlot()
            }
        }
    }

    private fun releaseSlot() {
        socketSlot.unlock()
        released?.complete(Unit)
    }

    override suspend fun awaitClosed() {
        released?.await()
    }

    private fun current() = synchronized(lock) { socket } ?: throw IOException("Connection closed")

    private suspend fun <T> blocking(work: () -> T): T = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { close() }
        io.execute {
            val result = runCatching(work)
            result.onSuccess { waiting.resume(it) }.onFailure {
                waiting.resumeWithException(when (it) {
                    is SecurityException -> IOException("Bluetooth access lost. Check the Nearby devices permission", it)
                    is IOException -> it
                    else -> IOException("Bluetooth failed: ${it.javaClass.simpleName}", it)
                })
            }
        }
    }

    private companion object {
        val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val io = Dispatchers.IO.asExecutor()
        // Reconnection creates a new transport, so ownership spans instances.
        val socketSlot = Mutex()
    }
}

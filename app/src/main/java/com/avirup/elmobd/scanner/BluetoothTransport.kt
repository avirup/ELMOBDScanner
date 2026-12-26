package com.avirup.elmobd.scanner

import android.annotation.SuppressLint
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import com.avirup.elmobd.engine.Transport
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.AbstractLongTimeSource
import kotlin.time.DurationUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine

// Bluetooth Classic serial port. Android's socket calls ignore cancellation and interrupts.
// Closing the socket is the only way to end one, so that is what cancelling does.
@SuppressLint("MissingPermission")
class BluetoothTransport(private val adapter: PairedAdapter) : Transport {
    private val lock = Any()
    private var socket: BluetoothSocket? = null
    private var closed = false

    override suspend fun open() = blocking {
        val fresh = adapter.device.createRfcommSocketToServiceRecord(SERIAL_PORT)
        val usable = synchronized(lock) { if (!closed) socket = fresh; !closed }
        if (!usable) {
            fresh.close()
            throw IOException("Connection closed")
        }
        fresh.connect()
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
        // Never under the lock. Closing can wait for a call that is still running.
        runCatching { old?.close() }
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
                    else -> IOException("Bluetooth failed", it)
                })
            }
        }
    }

    private companion object {
        val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val io = Dispatchers.IO.asExecutor()
    }
}

// Keeps counting while the phone sleeps, unlike the default clock.
object PhoneClock : AbstractLongTimeSource(DurationUnit.NANOSECONDS) {
    override fun read() = SystemClock.elapsedRealtimeNanos()
}

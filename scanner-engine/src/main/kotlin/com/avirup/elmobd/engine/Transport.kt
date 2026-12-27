package com.avirup.elmobd.engine

// A two-way stream of bytes. Bluetooth, a simulated adapter, and later BLE all look the same.
// One instance serves one physical connection and is never reopened.
interface Transport {
    // open and write throw IOException. Cancelling either one closes the connection, because
    // nobody can know how much was sent.
    suspend fun open()
    suspend fun write(bytes: ByteArray)
    // Null or IOException means the connection ended.
    suspend fun read(): ByteArray?
    // Safe from any thread, at any time, more than once. It can return before the adapter is free.
    // A later open waits for that, within the caller's time limit.
    fun close()
    // Called after close and after open has returned or been cancelled.
    suspend fun awaitClosed() {}
}

fun interface TransportFactory { fun create(): Transport }

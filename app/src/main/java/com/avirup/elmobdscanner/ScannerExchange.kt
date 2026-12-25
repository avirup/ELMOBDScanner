package com.avirup.elmobdscanner

import java.io.IOException
import java.util.concurrent.CompletableFuture

internal enum class ScannerOwner { IDENTIFICATION, DISCOVERY, PREVIEW, RECORDING, DIAGNOSTICS }

internal data class ScannerExchange(
    val connectionId: Long,
    val requestId: Long,
    val owner: ScannerOwner,
    val command: String,
    val sentMs: Long,
    val receivedMs: Long,
    val raw: String
) {
    val latencyMs get() = receivedMs - sentMs
}

// The scanner gave no prompt in time. Other I/O failures say nothing about the request.
internal class ScannerTimeout(val command: String, message: String) : IOException(message)

// One reservation per exchange. A prompt is a transport success even for NO DATA or ?.
// I/O failures complete exceptionally and invalidate the entire physical connection.
internal class PromptSlot(
    private val connectionId: Long,
    private val requestId: Long,
    private val owner: ScannerOwner,
    val command: String,
    private val sentMs: Long,
    timeoutMs: Long
) {
    val deadlineMs = sentMs + timeoutMs
    val result = CompletableFuture<ScannerExchange>()
    @Volatile var writeFinished = false

    fun receive(raw: String, now: Long) {
        if (raw.isBlank() && command != "ATI") return
        if (now >= deadlineMs) expire("$command timed out")
        else result.complete(ScannerExchange(connectionId, requestId, owner, command, sentMs, now, raw))
    }

    fun fail(reason: String) {
        result.completeExceptionally(IOException(reason))
    }

    fun expire(reason: String) {
        result.completeExceptionally(ScannerTimeout(command,reason))
    }
}

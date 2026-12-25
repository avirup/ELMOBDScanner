package com.avirup.elmobdscanner

import java.io.IOException
import java.util.concurrent.CompletableFuture

/*
 * The vocabulary for one question and answer with the ELM327 adapter.
 *
 * The adapter works like a chat over Bluetooth. The app sends a short text command such as
 * "010C" (engine speed). The adapter sends text back and finishes with a '>' character, called
 * the prompt, which means "ready for the next command". Replies carry no number saying which
 * command they answer, so the app keeps only one command outstanding at a time.
 *
 * This file only describes that conversation:
 *   ScannerOwner     who is asking
 *   PromptSlot       a question still waiting for its answer
 *   ScannerExchange  a finished question and answer
 *
 * ScannerConnection.kt does the Bluetooth work and is the only file that creates these objects.
 * Nothing here depends on Android, so this file can also run on an ordinary computer.
 */

/**
 * The part of the app that currently has the adapter to itself. ScannerConnection lends it to
 * one owner at a time, so a dashboard refresh cannot slip a command into the middle of a test.
 *
 * - [IDENTIFICATION]: the "who are you?" (ATI) command sent straight after connecting. Reserved
 *   for ScannerConnection itself.
 * - [DISCOVERY]: finding out which readings this car supports.
 * - [PREVIEW]: live values on screen when nothing is being recorded.
 * - [RECORDING]: an ordinary trip, including after it reconnects.
 * - [DIAGNOSTICS]: a test started from the Diagnostics screens.
 */
internal enum class ScannerOwner { IDENTIFICATION, DISCOVERY, PREVIEW, RECORDING, DIAGNOSTICS }

/**
 * One completed question and answer. It never changes once created.
 *
 * Both times count milliseconds since the phone started, not the time of day. That clock never
 * jumps when the phone corrects its date or time zone, so subtracting two values is always safe.
 */
internal data class ScannerExchange(
    /** Which Bluetooth connection this came from. Every reconnect gets a new number. */
    val connectionId: Long,
    /** Position within that connection: 1 for the first command, then 2, 3 and so on. */
    val requestId: Long,
    val owner: ScannerOwner,
    /** The text that was sent, for example "ATI" or "010C0D0B". */
    val command: String,
    /** Taken just before the command is written to Bluetooth. */
    val sentMs: Long,
    /** Taken when the '>' prompt arrives, so it marks the end of the reply. */
    val receivedMs: Long,
    /** Everything received before the prompt, not yet cleaned up or decoded. */
    val raw: String
) {
    /** The full round trip: Bluetooth both ways, the adapter, and the car's own response time. */
    val latencyMs get() = receivedMs - sentMs
}

/**
 * A command that is still waiting for its reply. Each slot is used for one command only.
 *
 * Two threads meet here. The worker that sent the command waits on [result]. The Bluetooth
 * reader thread calls [receive] when a prompt arrives, which wakes the worker up. If the link
 * drops instead, [fail] wakes it with an error. Whichever happens first wins, because a
 * CompletableFuture ignores every attempt to complete it after the first.
 *
 * A prompt counts as success even when the text is "NO DATA" or "?". The adapter did answer, and
 * the decoders decide later what the answer means. Only a lost link or a missed deadline is a
 * failure. ScannerConnection then closes the whole connection, because a late reply could
 * otherwise be mistaken for the answer to the next command.
 */
internal class PromptSlot(
    private val connectionId: Long,
    private val requestId: Long,
    private val owner: ScannerOwner,
    val command: String,
    private val sentMs: Long,
    timeoutMs: Long
) {
    /** The moment by which the reply must arrive, on the same clock as [sentMs]. */
    val deadlineMs = sentMs + timeoutMs

    /** Empty while waiting. Ends up holding either the finished exchange or an error. */
    val result = CompletableFuture<ScannerExchange>()

    /**
     * Set by the worker once the whole command has been handed to Bluetooth. The deadline timer
     * checks it so that it leaves a completed exchange alone but can still rescue a stuck write.
     * @Volatile makes the worker's change visible to the timer thread straight away.
     */
    @Volatile var writeFinished = false

    /** Called with the text that came before a prompt. [now] is when the prompt arrived. */
    fun receive(raw: String, now: Long) {
        // A prompt with no text in front of it is not an answer, so keep waiting for the real one.
        // ATI is the exception: a blank identity is accepted and shown as "Identity unavailable".
        if (raw.isBlank() && command != "ATI") return
        // The timer normally ends a late request first. This covers a reply that arrives at the
        // deadline before the timer has had a chance to run.
        if (now >= deadlineMs) fail("$command timed out")
        else result.complete(ScannerExchange(connectionId, requestId, owner, command, sentMs, now, raw))
    }

    /** Ends the wait with an error. Has no effect if the reply has already been accepted. */
    fun fail(reason: String) {
        result.completeExceptionally(IOException(reason))
    }
}

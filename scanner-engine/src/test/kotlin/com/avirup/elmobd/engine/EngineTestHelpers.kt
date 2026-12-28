package com.avirup.elmobd.engine

import kotlin.test.assertIs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.testTimeSource

internal val basicSettings = listOf("ATE0", "ATI", "ATL0", "ATS0", "ATH1", "ATM0")

internal fun TestScope.adapter(vararg replies: Pair<String, String>) = SimulatedAdapter(backgroundScope).apply {
    replies.forEach { (command, text) -> this.replies[command] = SimulatedAdapter.Answer(text) }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.executor(adapter: SimulatedAdapter, log: (WireEvent) -> Unit = {}) =
    CommandExecutor(adapter.transport(), backgroundScope, testTimeSource, log).also { it.start() }

internal fun SimulatedAdapter.taken() = received.toList().also { received.clear() }
internal fun reason(result: ExchangeResult<*>) = assertIs<ExchangeResult.LinkLost>(result).reason

internal fun hex(bytes: List<Int>) = bytes.joinToString("") { "%02X".format(it) }

// One reply as CAN frames, the way an adapter prints them.
internal fun frames(ecu: String, message: List<Int>): String {
    if (message.size <= 7) return ecu + hex(listOf(message.size) + message)
    val rest = message.drop(6).chunked(7).mapIndexed { i, part -> listOf(0x20 + (i + 1) % 16) + part + List(7 - part.size) { 0 } }
    return (listOf(listOf(0x10 + message.size / 256, message.size % 256) + message.take(6)) + rest).joinToString("\r") { ecu + hex(it) }
}

// Invented cars. No real VIN may stand in this repository.
internal const val CAR_ONE = "TESTCAR0000000001"
internal const val CAR_TWO = "TESTCAR0000000002"
internal fun vinReply(ecu: String, vin: String) = frames(ecu, listOf(0x49, 2, 1) + vin.map { it.code })
internal fun calibrationReply(ecu: String, id: String) = frames(ecu, listOf(0x49, 4, 1) + id.padEnd(16, '\u0000').map { it.code })

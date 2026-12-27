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

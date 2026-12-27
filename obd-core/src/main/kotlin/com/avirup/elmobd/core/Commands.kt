package com.avirup.elmobd.core

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// The only way to describe something the app sends. The constructor is internal and checks
// every command, so no other module can create a write, a reset of fault codes or free text.
class Command<out T> internal constructor(
    val wire: String,
    val timeout: Duration,
    private val interpret: (ElmReply) -> T
) {
    init { require(allowed.any { it.matches(wire) }) { "Command is not on the read-only list: $wire" } }

    fun value(reply: ElmReply): T = interpret(reply)
    override fun toString() = wire

    private companion object {
        val allowed = listOf(
            // ATSP is allowed only for automatic search. With a protocol it is saved in the adapter for good.
            Regex("ATZ|ATI|AT@1|STI|ATE0|ATL0|ATS0|ATH1|ATSP0|ATTPA[1-9]|ATM0|ATFE|ATDPN|ATRV|ATIGN"),
            Regex("01[0-9A-F]{2}")
        )
    }
}

object AdapterCommands {
    private val timeout = 5.seconds

    // A reset restarts the adapter, which takes about a second.
    val reset = Command("ATZ", timeout, ElmDecoder::firmware)
    val identify = Command("ATI", timeout, ElmDecoder::firmware)
    val description = Command("AT@1", timeout, ElmDecoder::text)
    // Answered only by adapters with an STN chip.
    val stnIdentity = Command("STI", timeout, ElmDecoder::text)

    val echoOff = setting("ATE0")
    val lineFeedsOff = setting("ATL0")
    val spacesOff = setting("ATS0")
    val headersOn = setting("ATH1")
    val automaticProtocol = setting("ATSP0")
    // Without this, some adapters save every protocol they find.
    val memoryOff = setting("ATM0")
    // After ERR94 or LV RESET an adapter leaves CAN out of its search. This ends that. It changes nothing in the car.
    val forgetFaults = setting("ATFE")
    // Try this protocol first, then search as usual. Unlike ATSPA, choosing it saves nothing.
    fun protocolHint(code: Char) = setting("ATTPA$code")

    val protocol = Command("ATDPN", timeout, ElmDecoder::protocolCode)
    val voltage = Command("ATRV", timeout, ElmDecoder::voltage)
    val ignition = Command("ATIGN", timeout, ElmDecoder::text)

    private fun setting(wire: String) = Command(wire, timeout) { it.ok }
}

object ObdCommands {
    // The first request makes the adapter search every protocol, so it needs far longer.
    val firstSupportPage = Command("0100", 35.seconds) { it }

    // Only once the protocol is known. A car that is busy may ask for five more seconds, and older cars are slow.
    private val known = 8.seconds
    fun supportPage(page: Int): Command<ElmReply> {
        require(SupportBitmap.isPage(page))
        return Command("01%02X".format(page), known) { it }
    }
}

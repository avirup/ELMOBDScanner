package com.avirup.elmobd.core

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// The only way to describe something the app sends. The constructor is internal and checks
// every command, so no other module can create a write, a reset of fault codes or free text.
open class Command<out T> internal constructor(
    val wire: String,
    val timeout: Duration,
    // The data bytes of each item asked from the car. Empty when only the adapter answers.
    val widths: Map<Int, Int> = emptyMap(),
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

class ReadCommand<out T> internal constructor(
    wire: String, timeout: Duration, widths: Map<Int, Int> = emptyMap(), interpret: (ElmReply) -> T
) : Command<T>(wire, timeout, widths, interpret)

// Keep one instance per read and time limit. Settings and resets always run separately.
private fun <T> read(wire: String, timeout: Duration, interpret: (ElmReply) -> T) =
    ReadCommand(wire, timeout, interpret = interpret)

private fun readPage(page: Int, timeout: Duration) = ReadCommand("01%02X".format(page), timeout,
    widths = mapOf(page to SupportBitmap.WIDTH)) { it }

object AdapterCommands {
    private val timeout = 5.seconds

    // A reset restarts the adapter, which takes about a second.
    val reset = Command("ATZ", timeout, interpret = ElmDecoder::firmware)
    val identify = read("ATI", timeout, ElmDecoder::firmware)
    val description = read("AT@1", timeout, ElmDecoder::text)
    // Answered only by adapters with an STN chip.
    val stnIdentity = read("STI", timeout, ElmDecoder::text)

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
    private val hints = Protocol.entries.associate { it.code to setting("ATTPA${it.code}") }
    fun protocolHint(code: Char) = requireNotNull(hints[code])

    val protocol = read("ATDPN", timeout, ElmDecoder::protocolCode)
    val voltage = read("ATRV", timeout, ElmDecoder::voltage)
    val ignition = read("ATIGN", timeout, ElmDecoder::text)

    private fun setting(wire: String) = Command(wire, timeout) { it.ok }
}

object ObdCommands {
    // The first request makes the adapter search every protocol, so it needs far longer.
    val firstSupportPage = readPage(0, 35.seconds)

    // Only once the protocol is known. A car that is busy may ask for five more seconds, and older cars are slow.
    private val pages = (0..255).filter { SupportBitmap.isPage(it) }.associateWith { readPage(it, 8.seconds) }

    fun supportPage(page: Int): ReadCommand<ElmReply> = requireNotNull(pages[page])
}

// The only requests a vehicle file may list. Both services just read, and no other service can be named.
object ManufacturerReads {
    private val allowed = Regex("21[0-9A-F]{2}|22[0-9A-F]{4}")
    // Can hold the VIN, which must not reach a log. See the conditions for step 5.
    private val identity = Regex("22F1[89][0-9A-F]")

    fun parse(text: String): RequestItem {
        require(allowed.matches(text)) { "Only services 21 and 22 can be read" }
        require(!identity.matches(text)) { "Identification cannot be read from a vehicle file" }
        return RequestItem(text.take(2).toInt(16), text.drop(2).toInt(16))
    }
}

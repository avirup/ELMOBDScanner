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
            Regex("ATZ|ATI|ATE0|ATL0|ATS0|ATH1|ATSP0|ATTPA[1-9]|ATM0|ATFE|ATDPN|ATRV"),
            // Whom the next request goes to: every ECU, or one of the standard diagnostic addresses.
            Regex("ATSH(7DF|7E[0-7]|DB33F1|DA(?!F1)[0-9A-F]{2}F1)"),
            // One support page or reading, or up to three readings together.
            Regex("01([0-9A-F]{2}){1,3}"), ManufacturerReads.allowed,
            // The VIN, the calibration ID, its check value and the name of the ECU.
            Regex("090[246A]"), Regex("22F1(8C|90)"),
            // Fault codes, the first freeze frame and results of the car's own tests. Service 04 clears codes and
            // service 08 drives parts of the car, so they must never be listed. See DiagnosticCommands.
            Regex("03|07|0A|02[0-9A-F]{2}00|06[0-9A-F]{2}")
        )
    }
}

// "ecu" is the reply address of the only ECU to ask. Null asks every ECU.
class ReadCommand<out T> internal constructor(
    wire: String, timeout: Duration, widths: Map<Int, Int> = emptyMap(), val ecu: String? = null,
    val protocol: Protocol? = null, private val special: RequestItem? = null,
    private val diagnostic: DiagnosticRequest? = null,
    // The length is not known, so whatever this ECU sends counts.
    private val anyLength: Boolean = false, interpret: (ElmReply) -> T
) : Command<T>(wire, timeout, widths, interpret) {
    // Coalesce only identical reads. A different address, layout or timeout needs its own exchange.
    fun sharesReply(other: ReadCommand<*>): Boolean = this === other ||
        (widths.isNotEmpty() && wire == other.wire && timeout == other.timeout &&
            ecu == other.ecu && protocol == other.protocol && widths == other.widths && special == other.special && anyLength == other.anyLength)

    // False when only the adapter answers.
    val asksCar get() = widths.isNotEmpty() || diagnostic != null

    // Many cars cannot tell who they are, so a missing answer does not mean that the car went silent.
    val isIdentity get() = special?.service == ObdDecoder.VEHICLE_INFO || isUdsIdentity
    internal val isUdsIdentity get() = wire == "22F18C" || wire == "22F190"

    fun answers(reply: BusReply): List<EcuAnswer<Map<Int, List<Int>>>> =
        if (diagnostic != null) diagnostic.answers(reply.protocol, reply.parts)
        else if (special == null) ObdDecoder.readings(reply, widths)
        else if (isUdsIdentity) {
            if (reply.protocol != protocol || ecu == null) emptyList()
            else ObdDecoder.udsIdentity(reply, special, ecu)
        }
        else if (isIdentity) ObdDecoder.vehicleInfoBytes(reply, special.item, widths.getValue(special.item))
        else if (reply.protocol != protocol) emptyList()
        else if (anyLength) ecu?.let { ObdDecoder.wholeReading(reply, special, it) }.orEmpty()
        else ObdDecoder.singleReading(reply, special, widths.getValue(special.item), ecu)

    // A list of codes can go on after a prompt, and damage before that still counts. Null for every other read.
    fun wholeList(protocol: Protocol, replies: List<BusReply>): List<EcuAnswer<Map<Int, List<Int>>>>? =
        diagnostic?.takeIf { it.joins }?.answers(protocol, replies.flatMap { it.parts })
}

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

    // Works out where an ECU listens from where it answers. Its replies need no further setting.
    fun askOnly(ecu: String): Command<Boolean> {
        require(Protocol.entries.any { it.isCan && it.isEcu(ecu) }) { "Not a diagnostic address" }
        return setting(if (ecu.length == 3) "ATSH%03X".format(ecu.toInt(16) - 8) else "ATSHDA${ecu.takeLast(2)}F1")
    }
    // The normal address again, for a bus with replies like this one.
    fun askEveryone(ecu: String) = setting(if (ecu.length == 3) "ATSH7DF" else "ATSHDB33F1")

    private fun setting(wire: String) = Command(wire, timeout) { it.ok }
}

object ObdCommands {
    // The first request makes the adapter search every protocol, so it needs far longer.
    val firstSupportPage = readPage(0, 35.seconds)

    // Only once the protocol is known. A car that is busy may ask for five more seconds, and older cars are slow.
    private val limit = 8.seconds
    private val pages = (0..255).filter { SupportBitmap.isPage(it) }.associateWith { readPage(it, limit) }

    fun supportPage(page: Int): ReadCommand<ElmReply> = requireNotNull(pages[page])

    const val GROUP = 3

    // Every ECU may answer, some with several calibration IDs.
    internal const val VIN_BYTES = 17
    internal const val CALIBRATION_BYTES = 16
    val vin = identity(2, VIN_BYTES)
    val calibration = identity(4, CALIBRATION_BYTES)
    // Each calibration has one check value of four bytes. Only a diagnostic scan asks for these two.
    val verification = identity(6, EcuInfo.VERIFICATION_BYTES)
    val ecuName = identity(0x0A, EcuInfo.NAME_BYTES)

    private fun identity(item: Int, bytes: Int): ReadCommand<ElmReply> {
        val request = RequestItem(ObdDecoder.VEHICLE_INFO, item)
        return ReadCommand(request.wire, limit, mapOf(item to bytes), special = request) { it }
    }

    // These two addressed reads belong to discovery only. Files can select a retry, never an address.
    fun engineSerial(protocol: Protocol, ecu: String) = identification(protocol, ecu, 0xF18C, 64)
    fun engineVin(protocol: Protocol, ecu: String) = identification(protocol, ecu, 0xF190, VIN_BYTES)

    private fun identification(protocol: Protocol, ecu: String, item: Int, limitBytes: Int): ReadCommand<ElmReply> {
        require(protocol.isCan && protocol.isEcu(ecu))
        val request = RequestItem(0x22, item)
        return ReadCommand(request.wire, limit, mapOf(item to limitBytes), ecu, protocol, request) { it }
    }

    // Standard readings with their lengths. Several in one request need a CAN car.
    fun readings(pids: Collection<Int>): ReadCommand<ElmReply> {
        val sorted = pids.sorted()
        require(sorted.size in 1..GROUP && sorted.distinct().size == sorted.size &&
            sorted.all { it in MeasurementCatalogue.standard.pids }) { "Ask for one to $GROUP distinct standard readings" }
        return ReadCommand("01" + sorted.joinToString("") { "%02X".format(it) }, limit,
            MeasurementCatalogue.standard.widths(sorted)) { it }
    }

    // Only for a request from a vehicle file that fits this car. "bytes" counts the data after the item.
    fun manufacturer(protocol: Protocol, ecu: String, request: RequestItem, bytes: Int): ReadCommand<ElmReply> {
        require(protocol.isEcu(ecu)) { "Not a diagnostic address on this CAN protocol" }
        ManufacturerReads.checkLength(protocol, request, bytes)
        val wire = request.wire
        ManufacturerReads.parse(wire)
        return ReadCommand(wire, limit, mapOf(request.item to bytes), ecu, protocol, request) { it }
    }

    // For a block that no file lists. It is one of the same permitted reads, only the length is not known before.
    fun unknown(protocol: Protocol, ecu: String, request: RequestItem): ReadCommand<ElmReply> {
        require(protocol.isEcu(ecu)) { "Not a diagnostic address on this CAN protocol" }
        ManufacturerReads.checkLength(protocol, request, 1)
        ManufacturerReads.parse(request.wire)
        val longest = protocol.maxMessageBytes - request.headerBytes
        return ReadCommand(request.wire, limit, mapOf(request.item to longest), ecu, protocol, request, anyLength = true) { it }
    }
}

// The only requests a vehicle file may list, and the block scan may try. Both services just read, and no other service can be named.
object ManufacturerReads {
    // Can hold the VIN. The app asks for that itself, and a vehicle file has no use for it.
    private const val IDENTITY = "218[01]|22F1[89][0-9A-F]"
    private val identity = Regex(IDENTITY)
    internal val allowed = Regex("(?!$IDENTITY)(21[0-9A-F]{2}|22[0-9A-F]{4})")

    fun permits(request: RequestItem) = allowed.matches(request.wire)

    fun checkLength(protocol: Protocol, request: RequestItem, bytes: Int) {
        require(protocol.isCan) { "manufacturer reads need a CAN protocol" }
        require(bytes in 1..(protocol.framing.maxMessageBytes - request.headerBytes)) { "impossible number of bytes" }
    }

    fun parse(text: String): RequestItem {
        require(!identity.matches(text)) { "Identification cannot be read from a vehicle file" }
        require(allowed.matches(text)) { "Only services 21 and 22 can be read" }
        return RequestItem(text.take(2).toInt(16), text.drop(2).toInt(16))
    }
}

package com.avirup.elmobd.core

import kotlin.time.Duration.Companion.seconds

// What a diagnostic scan may ask, besides the standard readings and the ECU information in ObdCommands.
// Every one of them only reads.
object DiagnosticCommands {
    private const val FREEZE_FRAME = 0x02
    private const val MONITORS = 0x06
    private const val FRAME = 0
    // The PID that names the fault code which caused the freeze frame.
    private const val CAUSE = 0x02
    // A code takes two bytes. Except on CAN, a message always holds three and fills up with zeros.
    private const val CODE_BYTES = 2
    private const val FIXED_CODES = 3 * CODE_BYTES
    private val limit = 8.seconds

    private val faults = FaultKind.entries.associateWith { kind ->
        read(DiagnosticRequest(kind.service, joins = true) { protocol, body -> codes(protocol, body) })
    }

    // Asks every ECU for its list. The data is two bytes for each code. See FaultCode.list.
    fun faultCodes(kind: FaultKind): ReadCommand<ElmReply> = faults.getValue(kind)

    val freezeCause = freeze(CAUSE, CODE_BYTES)

    fun freezePage(page: Int): ReadCommand<ElmReply> {
        require(SupportBitmap.isPage(page))
        return freeze(page, SupportBitmap.WIDTH)
    }

    // The layout is that of the same live reading.
    fun freezeReading(pid: Int) = freeze(pid, MeasurementCatalogue.standard.widths(listOf(pid)).getValue(pid))

    fun monitorPage(page: Int): ReadCommand<ElmReply> {
        require(SupportBitmap.isPage(page))
        return read(DiagnosticRequest(MONITORS, page) { _, body -> body.drop(1).takeIf { it.size == SupportBitmap.WIDTH } })
    }

    // Only for CAN. Older cars use this service differently, and each maker gives the numbers its own meaning.
    fun monitor(id: Int): ReadCommand<ElmReply> {
        require(SupportBitmap.isReading(id))
        return read(DiagnosticRequest(MONITORS, id) { _, body -> body.takeIf { MonitorResult.fits(it, id) } })
    }

    private fun freeze(pid: Int, width: Int) = read(DiagnosticRequest(FREEZE_FRAME, pid, FRAME) { _, body ->
        body.takeIf { it.size == width + 2 && it[1] == FRAME }?.drop(2)
    })

    private fun codes(protocol: Protocol, body: List<Int>): List<Int>? = when {
        // The count comes first, so a cut list is noticed. A repeated code is still a code, but zeros alone are none.
        protocol.isCan -> body.drop(1).takeIf {
            body.isNotEmpty() && it.size == body[0] * CODE_BYTES && (it.isEmpty() || FaultCode.list(it).isNotEmpty())
        }
        // This length is checked by the bus itself.
        protocol.framing == Framing.Kwp -> body.takeIf { it.isNotEmpty() && it.size % CODE_BYTES == 0 }
        else -> body.takeIf { it.size == FIXED_CODES }
    }

    private fun read(request: DiagnosticRequest) = ReadCommand(request.wire, limit, diagnostic = request) { it }
}

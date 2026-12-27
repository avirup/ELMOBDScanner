package com.avirup.elmobd.core

// What one ECU said about one request. Not data classes, because printing one must never reveal a VIN.
sealed interface EcuAnswer<out T> {
    val ecu: String

    class Data<T>(override val ecu: String, val value: T) : EcuAnswer<T>
    // The ECU's own reason. Some refusals mean "never", others only "not now".
    class Refused(override val ecu: String, val code: Int) : EcuAnswer<Nothing>
    // It asked for more time, and nothing followed.
    class Waiting(override val ecu: String) : EcuAnswer<Nothing>
    // It answered, but a part is missing, unreadable or has the wrong length.
    class Damaged(override val ecu: String) : EcuAnswer<Nothing>
    // A complete message about something else, so requests and replies may be out of step.
    class Mismatch(override val ecu: String) : EcuAnswer<Nothing>
}

// Compares a reply with its request. Gives one answer for each ECU that was heard, in the order they were
// first heard. No answers means that nothing readable arrived, which is not the same as "unsupported".
object ObdDecoder {
    private const val READINGS = 0x01
    private const val VEHICLE_INFO = 0x09
    private const val REFUSED = 0x7F
    private const val MORE_TIME = 0x78
    // Service, item, part number and four data bytes.
    private const val PART_BYTES = 7

    // "widths" holds each requested PID and its number of data bytes. An ECU leaves out what it does not
    // support, so a requested PID can be missing from the result.
    fun readings(reply: BusReply, widths: Map<Int, Int>): List<EcuAnswer<Map<Int, List<Int>>>> =
        answers(reply, READINGS, widths.keys) { _, bodies -> bodies.mapNotNull { split(it, widths) }.lastOrNull() }

    // Items such as calibration IDs, each "width" bytes long. Item 00 lists the supported items and has another layout.
    fun vehicleInfo(protocol: Protocol, reply: BusReply, item: Int, width: Int): List<EcuAnswer<List<List<Int>>>> {
        require(item != 0 && width > 0)
        return answers(reply, VEHICLE_INFO, setOf(item)) { ecu, bodies ->
            if (protocol.isCan) bodies.mapNotNull { counted(it, width) }.lastOrNull()
            // A damaged line may be one more part, even if the others look complete.
            else if (reply.parts.any { it is UnreadableLine && (it.ecu == null || it.ecu == ecu) }) null
            else numbered(bodies, width)
        }
    }

    private fun <T : Any> answers(reply: BusReply, service: Int, items: Set<Int>,
                                  read: (String, List<List<Int>>) -> T?): List<EcuAnswer<T>> =
        reply.parts.mapNotNull { it.ecu }.distinct().map { ecu ->
            val own = reply.parts.filter { it.ecu == ecu }
            val (refusals, bodies) = own.filterIsInstance<EcuMessage>().map { it.bytes }
                .partition { it.firstOrNull() == REFUSED && it.getOrNull(1) == service }
            // A message cut after the service byte is damaged. It does not belong to another request.
            if (bodies.any { it.firstOrNull() != service + 0x40 || (it.size > 1 && it[1] !in items) })
                return@map EcuAnswer.Mismatch(ecu)
            read(ecu, bodies)?.let { return@map EcuAnswer.Data(ecu, it) }
            if (bodies.isNotEmpty() || own.any { it is UnreadableLine } || refusals.any { it.size != 3 })
                return@map EcuAnswer.Damaged(ecu)
            val code = refusals.map { it[2] }.lastOrNull { it != MORE_TIME }
            if (code == null) EcuAnswer.Waiting(ecu) else EcuAnswer.Refused(ecu, code)
        }

    // Several readings follow each other as PID and data. One wrong length would shift all that follow,
    // so nothing is kept unless everything fits.
    private fun split(body: List<Int>, widths: Map<Int, Int>): Map<Int, List<Int>>? {
        val found = mutableMapOf<Int, List<Int>>()
        var at = 1
        while (at < body.size) {
            val pid = body[at]
            val end = at + 1 + (widths[pid] ?: return null)
            if (end > body.size || pid in found) return null
            found[pid] = body.subList(at + 1, end)
            at = end
        }
        return found.takeIf { it.isNotEmpty() }
    }

    // CAN: one message that says how many items it holds.
    private fun counted(body: List<Int>, width: Int): List<List<Int>>? {
        val count = body.getOrNull(2) ?: return null
        val data = body.drop(3)
        return if (count > 0 && data.size == count * width) data.chunked(width) else null
    }

    // Older protocols: parts of four bytes, numbered from 1. Zeros in front fill up an item, as in a VIN.
    private fun numbered(bodies: List<List<Int>>, width: Int): List<List<Int>>? {
        if (bodies.withIndex().any { (i, part) -> part.size != PART_BYTES || part[2] != i + 1 }) return null
        val data = bodies.flatMap { it.drop(3) }
        val filled = (width + 3) / 4 * 4
        val zeros = filled - width
        if (data.isEmpty() || data.size % filled != 0) return null
        val items = data.chunked(filled)
        if (items.any { item -> item.take(zeros).any { it != 0 } }) return null
        return items.map { it.drop(zeros) }
    }
}

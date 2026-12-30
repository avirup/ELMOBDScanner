package com.avirup.elmobd.core

// Service 22 names its items with two bytes, every other service with one.
data class RequestItem(val service: Int, val item: Int) {
    init { require(service in 1..255 && item in 0..(if (ObdDecoder.wide(service)) 0xFFFF else 0xFF)) }

    val wire get() = (if (ObdDecoder.wide(service)) "%02X%04X" else "%02X%02X").format(service, item)
    val isStandard get() = service == ObdDecoder.READINGS
    internal val headerBytes get() = if (ObdDecoder.wide(service)) 3 else 2

    companion object {
        fun standard(pid: Int) = RequestItem(ObdDecoder.READINGS, pid)
    }
}

// What one ECU said about one request.
sealed interface EcuAnswer<out T> {
    val ecu: String

    val confirmsCar get() = this is Data || this is Refused || this is Waiting

    // Only the decoder supplies payloads. Its collections are immutable.
    // "complete" is false when a part of a list may be missing. Diagnostics ignores damaged readings.
    class Data<T> internal constructor(override val ecu: String, val value: T, val request: RequestItem?,
                                       val complete: Boolean = true) : EcuAnswer<T>
    // The ECU's own reason. Some refusals mean "never", others only "not now".
    // A null item means that the refusal covered a group.
    class Refused(override val ecu: String, val code: Int, val service: Int, val singleItem: Int?) : EcuAnswer<Nothing> {
        // This ECU will never answer it. Any other reason can pass.
        val permanent get() = singleItem != null && code in NEVER
        private companion object { val NEVER = setOf(0x11, 0x12, 0x31) }
    }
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
    internal const val READINGS = 0x01
    internal const val VEHICLE_INFO = 0x09
    private const val BY_WIDE_ITEM = 0x22
    internal const val REFUSED = 0x7F
    internal const val MORE_TIME = 0x78
    private const val PART_DATA = 4

    fun readings(reply: BusReply, widths: Map<Int, Int>): List<EcuAnswer<Map<Int, List<Int>>>> {
        require(widths.isNotEmpty())
        for ((pid, width) in widths) {
            require(width in 1..(reply.protocol.maxMessageBytes - 2))
            require(SupportBitmap.isReading(pid) || (SupportBitmap.isPage(pid) && width == SupportBitmap.WIDTH))
        }
        if (widths.size == 1) {
            val (pid, width) = widths.entries.first()
            return singleReading(reply, RequestItem.standard(pid), width)
        }
        return answers(reply, READINGS, widths.keys) { bodies ->
            buildMap<Int, List<Int>> {
                // Commit a group only after every field fits.
                val group = mutableMapOf<Int, List<Int>>()
                for (body in bodies) {
                    group.clear()
                    if (split(body, widths, group)) putAll(group)
                }
            }.takeIf { it.isNotEmpty() }
        }
    }

    // One standard or manufacturer item. Addressed requests accept only the selected ECU.
    internal fun singleReading(reply: BusReply, request: RequestItem, width: Int, target: String? = null) =
        answers<Map<Int, List<Int>>>(reply, request.service, setOf(request.item), target = target) { bodies ->
            singlePayload(bodies, width, request.headerBytes)?.let { data -> buildMap { put(request.item, data) } }
        }

    // One manufacturer item of any length. It may even be empty.
    internal fun wholeReading(reply: BusReply, request: RequestItem, target: String) =
        answers<Map<Int, List<Int>>>(reply, request.service, setOf(request.item), target = target) { bodies ->
            bodies.lastOrNull { it.size >= request.headerBytes }?.let { body -> mapOf(request.item to body.drop(request.headerBytes)) }
        }

    // Identification data has no service 09 count byte. Serial length varies by supplier.
    internal fun udsIdentity(reply: BusReply, request: RequestItem, ecu: String) =
        answers<Map<Int, List<Int>>>(reply, request.service, setOf(request.item), target = ecu) { bodies ->
            val data = bodies.singleOrNull()?.drop(request.headerBytes) ?: return@answers null
            when (request.item) {
                0xF18C -> if (data.size !in 6..64) return@answers null
                0xF190 -> if (data.size != ObdCommands.VIN_BYTES) return@answers null
                else -> return@answers null
            }
            mapOf(request.item to data)
        }

    internal fun wide(service: Int) = service == BY_WIDE_ITEM

    // Service 09 item 00 has a bitmap instead of a count or a part number.
    fun vehicleInfoSupport(reply: BusReply): List<EcuAnswer<SupportBitmap>> =
        answers(reply, VEHICLE_INFO, setOf(0)) { bodies ->
            singlePayload(bodies, SupportBitmap.WIDTH)?.let { SupportBitmap(0, it) }
        }

    // The service and first item have already been matched by Responses.
    private fun singlePayload(bodies: List<List<Int>>, width: Int, head: Int = 2): List<Int>? =
        bodies.lastOrNull { it.size == width + head }?.subList(head, width + head)

    fun vehicleInfo(reply: BusReply, item: Int, width: Int): List<EcuAnswer<List<List<Int>>>> {
        val can = reply.protocol.isCan
        val limit = if (can) reply.protocol.maxMessageBytes - 3 else 255 * PART_DATA
        require(item in 1..255 && width in 1..limit)
        return answers(reply, VEHICLE_INFO, setOf(item), numbered = !can) { bodies ->
            if (can) bodies.asReversed().firstNotNullOfOrNull { counted(it, width) }
            else numberedItems(bodies, width)
        }
    }

    // Several items of one ECU follow each other. The caller knows their width.
    internal fun vehicleInfoBytes(reply: BusReply, item: Int, width: Int): List<EcuAnswer<Map<Int, List<Int>>>> =
        vehicleInfo(reply, item, width).map { answer ->
            when (answer) {
                is EcuAnswer.Data -> EcuAnswer.Data(answer.ecu, mapOf(item to answer.value.flatten()), answer.request, answer.complete)
                is EcuAnswer.Refused -> answer
                is EcuAnswer.Waiting -> answer
                is EcuAnswer.Damaged -> answer
                is EcuAnswer.Mismatch -> answer
            }
        }

    // An empty item set is a service-only request for a fault list.
    internal class Responses(private val ecu: String, private val service: Int,
                            private val items: Set<Int>, private val numbered: Boolean = false) {
        private val bodies = mutableListOf<List<Int>>()
        private var mismatch = false
        private var damaged = false
        private var waiting = false
        private var refusal: Int? = null

        fun damage() {
            damaged = true
            if (numbered) bodies.clear()
        }

        fun accept(part: BusPart) {
            if (part !is EcuMessage) return damage()
            val body = part.bytes
            when {
                body.firstOrNull() == REFUSED -> when {
                    body.size != 3 -> damage()
                    body[1] != service -> mismatch = true
                    body[2] == MORE_TIME -> waiting = true
                    else -> refusal = body[2]
                }
                body.isEmpty() || (items.isNotEmpty() && body.size < 2) -> damage()
                body[0] != service + 0x40 -> mismatch = true
                items.isEmpty() -> bodies.add(body)
                wide(service) && body.size < 3 -> damage()
                (if (wide(service)) body[1] * 256 + body[2] else body[1]) !in items -> mismatch = true
                numbered && (body.size != 3 + PART_DATA || body[2] != bodies.size + 1) -> damage()
                else -> bodies.add(body)
            }
        }

        fun <T : Any> answer(read: (List<List<Int>>) -> T?): EcuAnswer<T> {
            if (mismatch) return EcuAnswer.Mismatch(ecu)
            if (bodies.isNotEmpty()) {
                val value = read(bodies) ?: return EcuAnswer.Damaged(ecu)
                return EcuAnswer.Data(ecu, value, items.singleOrNull()?.let { RequestItem(service, it) }, complete = !damaged)
            }
            if (damaged) return EcuAnswer.Damaged(ecu)
            refusal?.let { return EcuAnswer.Refused(ecu, it, service, if (items.isEmpty()) 0 else items.singleOrNull()) }
            return if (waiting) EcuAnswer.Waiting(ecu) else EcuAnswer.Damaged(ecu)
        }
    }

    private fun <T : Any> answers(reply: BusReply, service: Int, items: Set<Int>, numbered: Boolean = false,
                                  target: String? = null, read: (List<List<Int>>) -> T?): List<EcuAnswer<T>> {
        val sources = linkedMapOf<String, Responses>()
        for (part in reply.parts) {
            val ecu = part.ecu
            if (ecu == null) {
                if (numbered) sources.values.forEach { it.damage() }
            } else if (target == null || target == ecu) {
                sources.getOrPut(ecu) { Responses(ecu, service, items, numbered) }.accept(part)
            }
        }
        return buildList { for (source in sources.values) add(source.answer(read)) }
    }

    // A later unexpected PID may mean that a missing byte shifted the fields. Reject the entire message.
    private fun split(body: List<Int>, widths: Map<Int, Int>, found: MutableMap<Int, List<Int>>): Boolean {
        var at = 1
        while (at < body.size) {
            val pid = body[at++]
            val width = widths[pid] ?: return false
            if (width > body.size - at || pid in found) return false
            found[pid] = body.subList(at, at + width)
            at += width
        }
        return true
    }

    private fun counted(body: List<Int>, width: Int): List<List<Int>>? {
        val count = body.getOrNull(2) ?: return null
        if (count == 0 || body.size - 3 != count * width) return null
        return buildList {
            for (at in 3 until body.size step width) add(body.subList(at, at + width))
        }
    }

    private fun numberedItems(bodies: List<List<Int>>, width: Int): List<List<Int>>? {
        val perItem = (width + PART_DATA - 1) / PART_DATA
        if (bodies.size % perItem != 0) return null
        val padding = perItem * PART_DATA - width
        return buildList {
            for (start in bodies.indices step perItem) {
                val first = bodies[start]
                for (i in 3 until 3 + padding) if (first[i] != 0) return null
                add(buildList<Int>(width) {
                    addAll(first.subList(3 + padding, first.size))
                    for (i in start + 1 until start + perItem) {
                        val part = bodies[i]
                        addAll(part.subList(3, part.size))
                    }
                })
            }
        }
    }
}

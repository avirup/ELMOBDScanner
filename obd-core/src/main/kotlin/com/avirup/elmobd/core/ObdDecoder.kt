package com.avirup.elmobd.core

// What one ECU said about one request. Not data classes, because printing one must never reveal a VIN.
sealed interface EcuAnswer<out T> {
    val ecu: String

    class Data<T>(override val ecu: String, val value: T) : EcuAnswer<T>
    // The ECU's own reason. Some refusals mean "never", others only "not now".
    // A null item means that the refusal covered a group.
    class Refused(override val ecu: String, val code: Int, val service: Int, val singleItem: Int?) : EcuAnswer<Nothing>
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
    private const val VEHICLE_INFO = 0x09
    private const val REFUSED = 0x7F
    private const val MORE_TIME = 0x78
    private const val PART_DATA = 4

    fun readings(reply: BusReply, widths: Map<Int, Int>): List<EcuAnswer<Map<Int, List<Int>>>> {
        require(widths.isNotEmpty())
        for ((pid, width) in widths) {
            require(pid in 0..255 && width in 1..(reply.protocol.maxMessageBytes - 2))
            if (SupportBitmap.isPage(pid)) require(width == SupportBitmap.WIDTH)
        }
        return answers(reply, READINGS, widths.keys) { bodies ->
            val merged = buildMap<Int, List<Int>> {
                for (body in bodies) split(body, widths)?.let { putAll(it) }
            }
            merged.takeIf { it.isNotEmpty() }
        }
    }

    // Service 09 item 00 has a bitmap instead of a count or a part number.
    fun vehicleInfoSupport(reply: BusReply): List<EcuAnswer<SupportBitmap>> =
        answers(reply, VEHICLE_INFO, setOf(0)) { bodies ->
            bodies.lastOrNull { it.size == 2 + SupportBitmap.WIDTH }?.let {
                SupportBitmap(0, it.subList(2, it.size))
            }
        }

    fun vehicleInfo(reply: BusReply, item: Int, width: Int): List<EcuAnswer<List<List<Int>>>> {
        val can = reply.protocol.isCan
        val limit = if (can) reply.protocol.maxMessageBytes - 3 else 255 * PART_DATA
        require(item in 1..255 && width in 1..limit)
        return answers(reply, VEHICLE_INFO, setOf(item), numbered = !can) { bodies ->
            if (can) bodies.asReversed().firstNotNullOfOrNull { counted(it, width) }
            else numberedItems(bodies, width)
        }
    }

    private class Responses {
        val bodies = mutableListOf<List<Int>>()
        var mismatch = false
        var damaged = false
        var refusal: Int? = null

        fun damage(numbered: Boolean) {
            damaged = true
            // Independent messages survive damage. Numbered parts must start again at one.
            if (numbered) bodies.clear()
        }
    }

    private fun <T : Any> answers(reply: BusReply, service: Int, items: Set<Int>, numbered: Boolean = false,
                                  read: (List<List<Int>>) -> T?): List<EcuAnswer<T>> {
        val sources = linkedMapOf<String, Responses>()
        for (part in reply.parts) {
            val ecu = part.ecu
            if (ecu == null) {
                if (numbered) sources.values.forEach { it.damage(true) }
                continue
            }
            val own = sources.getOrPut(ecu) { Responses() }
            if (part !is EcuMessage) {
                own.damage(numbered)
                continue
            }
            val body = part.bytes
            when {
                body.firstOrNull() == REFUSED -> when {
                    body.size != 3 -> own.damage(numbered)
                    body[1] != service -> own.mismatch = true
                    body[2] != MORE_TIME -> own.refusal = body[2]
                }
                body.size < 2 -> own.damage(numbered)
                body[0] != service + 0x40 || body[1] !in items -> own.mismatch = true
                numbered && (body.size != 3 + PART_DATA || body[2] != own.bodies.size + 1) -> own.damage(true)
                else -> own.bodies.add(body)
            }
        }
        return buildList {
            for ((ecu, own) in sources) {
                val data = if (own.mismatch) null else read(own.bodies)
                val code = own.refusal
                add(when {
                    own.mismatch -> EcuAnswer.Mismatch(ecu)
                    data != null -> EcuAnswer.Data(ecu, data)
                    own.damaged || own.bodies.isNotEmpty() -> EcuAnswer.Damaged(ecu)
                    code != null -> EcuAnswer.Refused(ecu, code, service, items.singleOrNull())
                    else -> EcuAnswer.Waiting(ecu)
                })
            }
        }
    }

    // A later unexpected PID may mean that a missing byte shifted the fields. Reject the entire message.
    private fun split(body: List<Int>, widths: Map<Int, Int>): Map<Int, List<Int>>? {
        val found = mutableMapOf<Int, List<Int>>()
        var at = 1
        while (at < body.size) {
            val pid = body[at++]
            val width = widths[pid] ?: return null
            if (width > body.size - at || pid in found) return null
            found[pid] = body.subList(at, at + width)
            at += width
        }
        return found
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
        if (bodies.isEmpty() || bodies.size % perItem != 0) return null
        val padding = perItem * PART_DATA - width
        return buildList {
            for (start in bodies.indices step perItem) {
                add(buildList {
                    for (index in start until start + perItem) {
                        val part = bodies[index]
                        val from = if (index == start) 3 + padding else 3
                        for (i in 3 until from) if (part[i] != 0) return null
                        addAll(part.subList(from, part.size))
                    }
                })
            }
        }
    }
}

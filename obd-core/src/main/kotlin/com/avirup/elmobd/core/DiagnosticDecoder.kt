package com.avirup.elmobd.core

// One request of a diagnostic scan and how its reply is laid out. "read" gets a message without its service byte,
// and gives null when the message has the wrong length. "joins" adds up all messages of an ECU, because older cars
// split a long list of codes over several.
internal class DiagnosticRequest(private val service: Int, private val item: Int? = null, frame: Int? = null,
                                 val joins: Boolean = false, private val read: (Protocol, List<Int>) -> List<Int>?) {
    val wire = listOfNotNull(service, item, frame).joinToString("") { "%02X".format(it) }

    // The data of each ECU is under the item, or under the service for a list of codes.
    fun answers(protocol: Protocol, parts: List<BusPart>): List<EcuAnswer<Map<Int, List<Int>>>> {
        val items = setOfNotNull(item)
        val sources = linkedMapOf<String, ObdDecoder.Responses>()
        // Older cars do not number lines. Damage can obscure even the sending ECU.
        val gap = parts.any { it is UnreadableLine && (it.ecu == null || !protocol.isCan) }
        for (part in parts) {
            val ecu = part.ecu ?: continue
            sources.getOrPut(ecu) { ObdDecoder.Responses(ecu, service, items) }.accept(part)
        }
        return sources.values.map { source ->
            if (gap) source.damage()
            source.answer { bodies ->
                val valid = bodies.mapNotNull { read(protocol, it.drop(1)) }
                if (valid.size != bodies.size) source.damage()
                if (valid.isEmpty()) null
                else mapOf((item ?: service) to if (joins) valid.flatten() else valid.last())
            }
        }
    }
}

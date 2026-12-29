package com.avirup.elmobd.core

// One request of a diagnostic scan and how its reply is laid out. "read" gets a message without its service byte,
// and gives null when the message has the wrong length. "joins" adds up all messages of an ECU, because older cars
// split a long list of codes over several.
internal class DiagnosticRequest(private val service: Int, private val item: Int? = null, frame: Int? = null,
                                 val joins: Boolean = false, private val read: (Protocol, List<Int>) -> List<Int>?) {
    val wire = listOfNotNull(service, item, frame).joinToString("") { "%02X".format(it) }

    // The data of each ECU is under the item, or under the service for a list of codes.
    fun answers(protocol: Protocol, parts: List<BusPart>): List<EcuAnswer<Map<Int, List<Int>>>> {
        val sources = linkedMapOf<String, Heard>()
        // Older cars do not number the lines, and a damaged one can seem to come from the wrong ECU.
        var gap = false
        for (part in parts) {
            val ecu = part.ecu
            if (part is UnreadableLine && (ecu == null || !protocol.isCan)) gap = true
            if (ecu != null) sources.getOrPut(ecu) { Heard(ecu) }.accept(protocol, part)
        }
        return buildList { for (heard in sources.values) add(heard.answer(gap)) }
    }

    private inner class Heard(private val ecu: String) {
        private val data = mutableListOf<List<Int>>()
        private var damaged = false
        private var mismatch = false
        private var waiting = false
        private var refusal: Int? = null

        fun accept(protocol: Protocol, part: BusPart) {
            if (part !is EcuMessage) {
                damaged = true
                return
            }
            val body = part.bytes
            when {
                body.firstOrNull() == ObdDecoder.REFUSED -> when {
                    body.size != 3 -> damaged = true
                    body[1] != service -> mismatch = true
                    body[2] == ObdDecoder.MORE_TIME -> waiting = true
                    else -> refusal = body[2]
                }
                body.firstOrNull() != service + 0x40 -> mismatch = true
                item != null && body.size < 2 -> damaged = true
                item != null && body[1] != item -> mismatch = true
                else -> {
                    val found = read(protocol, body.drop(1))
                    if (found == null) damaged = true
                    else {
                        if (!joins) data.clear()
                        data.add(found)
                    }
                }
            }
        }

        fun answer(gap: Boolean): EcuAnswer<Map<Int, List<Int>>> = when {
            mismatch -> EcuAnswer.Mismatch(ecu)
            data.isNotEmpty() -> EcuAnswer.Data(ecu, mapOf((item ?: service) to data.flatten()),
                item?.let { RequestItem(service, it) }, complete = !damaged && !gap)
            damaged -> EcuAnswer.Damaged(ecu)
            // A list of codes has no item. The refusal still covers exactly what was asked.
            refusal != null -> EcuAnswer.Refused(ecu, checkNotNull(refusal), service, item ?: 0)
            waiting -> EcuAnswer.Waiting(ecu)
            else -> EcuAnswer.Damaged(ecu)
        }
    }
}

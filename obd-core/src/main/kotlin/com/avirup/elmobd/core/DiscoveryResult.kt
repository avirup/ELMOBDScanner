package com.avirup.elmobd.core

// What the car has said about itself so far. The support pages are the facts, and whether one reading is
// supported is worked out from them. A new reply gives a new result, so a reader never sees half of one.
class DiscoveryResult private constructor(
    val vehicle: VehicleScope, val protocol: Evidence<Protocol>,
    // ECUs that sent a valid message. A damaged line can show a wrong address, so it does not count.
    val ecus: Set<String>,
    private val pages: Map<String, Map<Int, Evidence<SupportBitmap>>>
) {
    constructor(vehicle: VehicleScope) : this(vehicle, Evidence.NotAsked, emptySet(), emptyMap())

    // Pages that an ECU has or announced, and that still lack a complete answer from it. Lowest first.
    val unresolved: List<Int> get() = pages.keys.mapNotNull(::nextPage).distinct().sorted()

    fun page(ecu: String, page: Int): Evidence<SupportBitmap> = pages[ecu]?.get(page) ?: Evidence.NotAsked

    fun support(ecu: String, pid: Int): Evidence<Boolean> {
        val fact = Fact.Support(vehicle, ecu, pid)
        val number = SupportBitmap.pageOf(pid)
        return when (val page = page(ecu, number)) {
            is Evidence.Known -> Evidence.support(page.value, page.origin.copy(fact = fact))
            // Refusing the list says nothing about the readings on it.
            is Evidence.Unsupported -> Evidence.NotAnswered(page.refusal)
            is Evidence.NotAnswered -> page
            Evidence.Invalid -> Evidence.Invalid
            Evidence.NotAsked -> lastPage(ecu)?.takeIf { it.value.page < number }
                ?.let { Evidence.Unsupported(it.origin.copy(fact = fact)) } ?: Evidence.NotAsked
        }
    }

    // Adds the answers to one page request. An ECU that owed this page and stayed quiet is "not answered".
    fun with(protocol: Protocol, page: Int, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Long,
             adapter: Firmware?): DiscoveryResult {
        val known = this.protocol
        // Addresses belong to a protocol, so nothing carries over to another one.
        if (known is Evidence.Known && known.value != protocol)
            return DiscoveryResult(vehicle).with(protocol, page, answers, at, adapter)
        fun origin(ecu: String?, id: String) = Origin(Fact.Discovery(vehicle, ecu, id), Source.Connection, at, adapter)

        val news = linkedMapOf<String, Evidence<SupportBitmap>>()
        for (ecu in pages.keys) if (nextPage(ecu) == page) news[ecu] = Evidence.NotAnswered()
        for (answer in answers) news[answer.ecu] = evidence(answer, page, origin(answer.ecu, "support.%02X".format(page)))
        val merged = buildMap {
            putAll(pages)
            for ((ecu, evidence) in news) put(ecu, buildMap {
                pages[ecu]?.let { putAll(it) }
                put(page, evidence.over(page(ecu, page)))
            })
        }
        val heard = answers.filter { it.confirmsCar }.map { it.ecu }
        val named = if (heard.isNotEmpty()) Evidence.discovery(protocol, origin(null, "protocol")) else known
        return DiscoveryResult(vehicle, named, buildSet { addAll(ecus); addAll(heard) }, merged)
    }

    private fun evidence(answer: EcuAnswer<Map<Int, List<Int>>>, page: Int, origin: Origin): Evidence<SupportBitmap> {
        fun without(answer: EcuAnswer<Nothing>) = Evidence.of(answer, origin, RequestItem.standard(page))
        return when (answer) {
            is EcuAnswer.Data -> Evidence.discovery(SupportBitmap(page, answer.value.getValue(page)), origin)
            is EcuAnswer.Refused -> without(answer)
            is EcuAnswer.Waiting -> without(answer)
            is EcuAnswer.Damaged -> without(answer)
            is EcuAnswer.Mismatch -> without(answer)
        }
    }

    // The page that announces no other, so the ECU has nothing after it.
    private fun lastPage(ecu: String): Evidence.Known<SupportBitmap>? {
        var known = page(ecu, 0) as? Evidence.Known ?: return null
        while (true) known = page(ecu, known.value.nextPage ?: return known) as? Evidence.Known ?: return null
    }

    // Each page announces the next one, so the first gap ends the chain. A refused page ends it for good.
    private fun nextPage(ecu: String): Int? {
        var page = 0
        while (true) {
            when (val known = page(ecu, page)) {
                is Evidence.Known -> page = known.value.nextPage ?: return null
                is Evidence.Unsupported -> return null
                else -> return page
            }
        }
    }
}

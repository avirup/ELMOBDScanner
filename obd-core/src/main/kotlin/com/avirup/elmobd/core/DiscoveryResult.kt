package com.avirup.elmobd.core

// Immutable snapshot. A damaged address may warrant a retry, but cannot qualify an ECU for file reads.
class DiscoveryResult private constructor(
    val vehicle: VehicleScope, val protocol: Evidence<Protocol>,
    val ecus: Set<String>,
    private val pages: Map<String, Map<Int, Evidence<SupportBitmap>>>
) {
    constructor(vehicle: VehicleScope) : this(vehicle, Evidence.NotAsked, emptySet(), emptyMap())

    // An ECU can first be heard on a page requested for another ECU.
    private val pending = pages.mapValues { (ecu, replies) ->
        buildSet {
            add(0)
            for (reply in replies.values) if (reply is Evidence.Known) reply.value.nextPage?.let { add(it) }
            removeAll { page(ecu, it).origin != null }
        }
    }
    val unresolved: List<Int> = buildList { addAll(pending.values.flatten().toSortedSet()) }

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
            Evidence.NotAsked -> terminal(ecu, number)?.let { Evidence.Unsupported(it.copy(fact = fact)) }
                ?: Evidence.NotAsked
        }
    }

    // Only the highest complete page can rule out all subsequent readings.
    private val last = pages.mapValues { (_, replies) ->
        replies.values.filterIsInstance<Evidence.Known<SupportBitmap>>().maxByOrNull { it.value.page }
    }

    private fun terminal(ecu: String, number: Int): Origin? =
        last[ecu]?.takeIf { it.value.nextPage == null && it.value.page < number }?.origin

    fun with(protocol: Protocol, page: Int, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Long,
             adapter: Firmware?): DiscoveryResult {
        require(SupportBitmap.isPage(page))
        fun origin(ecu: String?, id: String) = Origin(Fact.Discovery(vehicle, ecu, id), Source.Connection, at, adapter)

        val request = RequestItem.standard(page)
        val news = linkedMapOf<String, Evidence<SupportBitmap>>()
        val heard = mutableSetOf<String>()
        for (answer in answers) {
            val source = origin(answer.ecu, "support.%02X".format(page))
            val evidence = when (answer) {
                is EcuAnswer.Data -> {
                    val bytes = answer.value[page]
                    if (answer.request != request || bytes == null || bytes.size != SupportBitmap.WIDTH) Evidence.Invalid
                    else Evidence.discovery(SupportBitmap(page, bytes), source)
                }
                is EcuAnswer.Refused -> if (answer.service == request.service && answer.singleItem == page)
                    Evidence.of(answer, source, request) else Evidence.Invalid
                is EcuAnswer.Waiting -> Evidence.of(answer, source, request)
                is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Evidence.Invalid
            }
            if (answer.confirmsCar && evidence !== Evidence.Invalid) heard.add(answer.ecu)
            news[answer.ecu] = evidence
        }

        // A damaged reply on a different bus cannot invalidate a confirmed protocol.
        val changed = this.protocol is Evidence.Known && this.protocol.value != protocol
        if (changed && heard.isEmpty()) return this
        val prior = if (changed) DiscoveryResult(vehicle) else this
        for ((ecu, missing) in prior.pending) if (page in missing) news.putIfAbsent(ecu, Evidence.NotAnswered())
        val merged = buildMap {
            putAll(prior.pages)
            for ((ecu, evidence) in news) {
                if (evidence !is Evidence.Known && prior.terminal(ecu, page) != null) continue
                put(ecu, buildMap {
                    prior.pages[ecu]?.let { putAll(it) }
                    // A newer terminal bitmap withdraws all later pages for this ECU.
                    if (evidence is Evidence.Known && evidence.value.nextPage == null) keys.removeAll { it > page }
                    put(page, evidence.over(prior.page(ecu, page)))
                })
            }
        }
        val named = if (heard.isNotEmpty()) Evidence.discovery(protocol, origin(null, "protocol")) else prior.protocol
        return DiscoveryResult(vehicle, named, buildSet { addAll(prior.ecus); addAll(heard) }, merged)
    }
}

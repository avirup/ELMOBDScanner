package com.avirup.elmobd.core

// Immutable snapshot. A damaged address may warrant a retry, but cannot qualify an ECU for file reads.
class DiscoveryResult private constructor(
    val vehicle: VehicleScope, val protocol: Evidence<Protocol>,
    val ecus: Set<String>,
    private val pages: Map<String, Map<Int, Evidence<SupportBitmap>>>,
    val identity: VehicleIdentity
) {
    constructor(vehicle: VehicleScope) : this(vehicle, Evidence.NotAsked, emptySet(), emptyMap(), VehicleIdentity(vehicle))

    // An ECU can first be heard on a page requested for another ECU.
    private class Chain(val missing: Set<Int>, val last: Evidence.Known<SupportBitmap>?)

    private val chains = pages.mapValues { (ecu, replies) ->
        var last: Evidence.Known<SupportBitmap>? = null
        val missing = buildSet {
            add(0)
            for (reply in replies.values) if (reply is Evidence.Known) {
                if (reply.value.page > (last?.value?.page ?: -1)) last = reply
                reply.value.nextPage?.let { add(it) }
            }
            if (ecu !in ecus && replies.values.all { it.origin?.source == Source.LocalCopy }) clear()
            else removeAll { replies[it]?.origin != null }
        }
        Chain(missing, last)
    }
    val unresolved: List<Int> = buildList { addAll(chains.values.flatMap { it.missing }.toSortedSet()) }

    // Every ECU that has shown what it supports, also on an earlier connection.
    val described: Set<String> = buildSet { for ((ecu, replies) in pages) if (replies[0] is Evidence.Known) add(ecu) }

    // Snapshots share the immutable pages of untouched ECUs.
    fun samePages(other: DiscoveryResult, ecu: String) =
        vehicle === other.vehicle && pages[ecu] === other.pages[ecu]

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
    private fun terminal(ecu: String, number: Int): Origin? =
        chains[ecu]?.last?.takeIf { it.value.nextPage == null && it.value.page < number }?.origin

    // What a new connection to the same car starts with. Its own answers replace these.
    fun reopened() = DiscoveryResult(vehicle, protocol.reopened(), emptySet(), buildMap {
        for ((ecu, replies) in pages) {
            val saved = replies.filterValues { it is Evidence.Known }.mapValues { it.value.reopened() }
            if (saved.isNotEmpty()) put(ecu, saved)
        }
    }, identity.reopened())

    fun with(command: ReadCommand<*>, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Long, adapter: Firmware?,
             scope: AdapterScope? = null): DiscoveryResult {
        val next = identity.with(command, answers, at, adapter, scope)
        // An ECU with new software can support other readings, even if its first page is the same.
        val renewed = next.calibrationsByEcu.filter { (ecu, codes) ->
            next.calibrations(ecu).origin?.source == Source.Connection &&
                identity.calibrationsByEcu[ecu]?.let { it != codes } == true
        }.keys
        return DiscoveryResult(vehicle, protocol, ecus, pages.mapValues { (ecu, replies) ->
            if (ecu in renewed) replies.filterValues { it.origin?.source != Source.LocalCopy } else replies
        }.filterValues { it.isNotEmpty() }, next)
    }

    // The driver's car was recognised. Its saved facts fill in what this connection has not said. "saved" comes
    // from SavedFacts and has the same scope.
    fun joined(saved: DiscoveryResult): DiscoveryResult {
        require(vehicle === saved.vehicle) { "Facts belong to another vehicle" }
        // The addresses of another bus mean nothing here.
        if (protocol is Evidence.Known && saved.protocol is Evidence.Known && protocol.value != saved.protocol.value) return this
        val merged = buildMap {
            for (ecu in saved.pages.keys + pages.keys) {
                val now = pages[ecu].orEmpty()
                val old = saved.pages[ecu].orEmpty().toMutableMap()
                val code = identity.calibrationsByEcu[ecu]
                val oldCode = saved.identity.calibrationsByEcu[ecu]
                if (code != null && oldCode != null && code != oldCode) old.clear()
                for ((number, page) in now) if (page is Evidence.Known) {
                    val before = old[number]
                    if (page.value.nextPage == null || before != null && outdated(before, page.value)) old.keys.removeAll { it > number }
                }
                put(ecu, old + now.mapValues { (number, page) -> page.over(old[number] ?: Evidence.NotAsked) })
            }
        }
        return DiscoveryResult(vehicle, protocol.over(saved.protocol), ecus, merged, identity.joined(saved.identity))
    }

    // Everything worth keeping for the next time.
    fun saved(): SavedFacts {
        fun <T, R> Evidence<T>.seen(change: (T) -> R): Seen<R>? = (this as? Evidence.Known)
            ?.takeIf { it.origin.source.fromCar }?.let { Seen(change(it.value), it.origin.at!!, it.origin.adapter, it.origin.adapterScope) }
        val vins = identity.knownVins()
        val codes = identity.knownCalibrations()
        return SavedFacts(protocol.seen { it }, buildMap {
            for (ecu in described + vins.keys + codes.keys) put(ecu, SavedEcu(vins[ecu]?.seen { it }, codes[ecu]?.seen { it }, buildMap {
                // An ECU may answer a later page and the identity request but never page zero.
                if (ecu in described) for ((number, page) in pages[ecu].orEmpty()) {
                    page.seen { it.bytes }?.let { put(number, it) }
                }
            }))
        })
    }

    // The app has stopped asking who this is, so what is missing stays missing on this connection.
    fun identified() = if (identity.complete) this else DiscoveryResult(vehicle, protocol, ecus, pages, identity.completed())

    // "before" is what earlier connections of the same scope had found.
    fun isOtherCar(before: DiscoveryResult, main: String?) = identity.isOtherCar(before.identity, main, this, before)

    // Another car gets its own scope and only what this connection said.
    fun movedTo(other: VehicleScope) = DiscoveryResult(other, protocol.movedTo(other), ecus, buildMap {
        for ((ecu, replies) in pages) {
            val own = replies.filterValues { it.origin?.source != Source.LocalCopy }.mapValues { it.value.movedTo(other) }
            if (own.isNotEmpty()) put(ecu, own)
        }
    }, identity.movedTo(other))

    // The same ECU can have got new software, so a list from an earlier connection is worth only as much as
    // the one that announced it.
    private fun outdated(before: Evidence<SupportBitmap>, now: SupportBitmap) = before is Evidence.Known &&
        before.origin.source != Source.Connection && (before.value.pids != now.pids || before.value.nextPage != now.nextPage)

    fun with(protocol: Protocol, page: Int, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Long,
             adapter: Firmware?, scope: AdapterScope? = null): DiscoveryResult {
        require(SupportBitmap.isPage(page))
        fun origin(ecu: String?, id: String) = Origin(Fact.Discovery(vehicle, ecu, id), Source.Connection, at, adapter, scope)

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
        for ((ecu, chain) in prior.chains) if (page in chain.missing) news.putIfAbsent(ecu, Evidence.NotAnswered())
        val merged = buildMap {
            putAll(prior.pages)
            for ((ecu, evidence) in news) {
                if (evidence !is Evidence.Known && prior.terminal(ecu, page) != null) continue
                put(ecu, buildMap<Int, Evidence<SupportBitmap>> {
                    prior.pages[ecu]?.let { putAll(it) }
                    // A newer terminal bitmap withdraws all later pages for this ECU.
                    if (evidence is Evidence.Known) {
                        if (evidence.value.nextPage == null) keys.removeAll { it > page }
                        else if (outdated(prior.page(ecu, page), evidence.value))
                            entries.removeAll { (number, old) -> number > page && old.origin?.source == Source.LocalCopy }
                    }
                    put(page, evidence.over(prior.page(ecu, page)))
                })
            }
        }
        val named = if (heard.isNotEmpty()) Evidence.discovery(protocol, origin(null, "protocol")) else prior.protocol
        return DiscoveryResult(vehicle, named, buildSet { addAll(prior.ecus); addAll(heard) }, merged, prior.identity)
    }

    companion object {
        // What SavedFacts brings back. No ECU has answered yet.
        internal fun of(vehicle: VehicleScope, protocol: Evidence<Protocol>, pages: Map<String, Map<Int, Evidence<SupportBitmap>>>,
                        identity: VehicleIdentity) = DiscoveryResult(vehicle, protocol, emptySet(), pages, identity)
    }
}

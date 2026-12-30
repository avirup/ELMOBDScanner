package com.avirup.elmobd.engine

import com.avirup.elmobd.core.ManufacturerReads
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.FoundBlock
import com.avirup.elmobd.vehicles.IdSet
import com.avirup.elmobd.vehicles.SearchEnd
import java.util.BitSet

// What an ECU said about one ID.
internal sealed interface Probe {
    class Block(val bytes: Int) : Probe
    class Refused(val code: Int) : Probe
    data object Silent : Probe
    data object Damaged : Probe
}

// Every ID from this one to the end, in order. "again" also asks those that were already tried.
data class FullCheck(val from: Int, val again: Boolean = false)

// Which IDs of one service of one ECU are tried, and in which order. It knows nothing of the connection.
// Without "full" it is the quick search.
internal class BlockCourse(private val before: BlockSearch, private val full: FullCheck? = null) {
    val ecu = before.ecu
    val service = before.service
    private val tried = before.tried.bits()
    private val blocks = before.blocks.associate { it.request to it.bytes }.toMutableMap()
    private val locked = before.locked.bits()
    // Blocks and locked ones.
    private val hits = (locked.clone() as BitSet).apply { for (block in before.blocks) set(ManufacturerReads.parse(block.request).item) }
    // What this run still asks. The quick search also asks the neighbours of a hit.
    private val open = full?.let(before::open) ?: BitSet().apply { for (id in quickIds(service)) if (!tried[id]) set(id) }
    private val order = if (full == null) quickIds(service) else IntArray(0)
    private val planned = if (full == null) order.size else if (full.again) open.cardinality() else idCount(service)
    // What this run does not ask a second time.
    private val done = if (full?.again == true) BitSet() else tried.clone() as BitSet
    private var index = 0
    private val walks = ArrayDeque<Walk>()
    private var silent = 0
    // Silence only means something at the very beginning.
    private var heard = before.tried.size > 0
    private val unsupported = mutableSetOf<Int>()
    private var over = false
    private var end = before.end

    // Blocks lie in groups, so the neighbours of one that exists are tried in both directions.
    private class Walk(var at: Int, val step: Int) { var misses = 0 }

    init {
        // An earlier run may have stopped inside a group.
        if (full == null && wide) hits.stream().forEach { id ->
            if (!hits[id + 1]) walks += Walk(id + 1, 1)
            if (id > 0 && !hits[id - 1]) walks += Walk(id - 1, -1)
        }
    }

    val total get() = planned
    val left get() = open.cardinality()
    val asked get() = if (full?.again == false) tried.cardinality() else planned - left
    val found get() = blocks.size
    val search get() = BlockSearch(ecu, service, blocks.map { FoundBlock(it.key, it.value) }.sortedBy { it.request }, IdSet.of(locked), IdSet.of(tried),
        end = if (tried.cardinality() >= idCount(service)) SearchEnd.Complete else end.takeUnless { it == SearchEnd.Silent && !hits.isEmpty() },
        // The next one when it is stopped, and the start after the last one.
        at = if (full == null) before.at else maxOf(0, open.nextSetBit(0)),
        again = if (full == null) before.again else full.again && !open.isEmpty())

    // Null at the end.
    fun next(): RequestItem? {
        if (over) return null
        while (walks.isNotEmpty()) {
            val walk = walks.first()
            if (walk.misses >= NEAR || walk.at !in 0..lastId(service) || !permitted(service)[walk.at]) walks.removeFirst()
            else if (!done[walk.at]) return RequestItem(service, walk.at)
            else walk.move(hits[walk.at])
        }
        while (index < order.size && !open[order[index]]) index++
        val id = if (full != null) open.nextSetBit(0) else order.getOrElse(index) { -1 }
        if (id >= 0) return RequestItem(service, id)
        over = true
        if (full == null) end = SearchEnd.Complete
        return null
    }

    fun take(request: RequestItem, answer: Probe) {
        val id = request.item
        val exists = answer is Probe.Block || answer is Probe.Refused && answer.code in LOCKED
        done.set(id)
        open.clear(id)
        // A damaged reply says nothing, so a later run asks again.
        if (answer != Probe.Damaged) tried.set(id)
        if (exists) hits.set(id)
        when (answer) {
            is Probe.Block -> if (answer.bytes > 0) {
                blocks[request.wire] = answer.bytes
                locked.clear(id)
            }
            // What answered before stays a block. It may only be locked now.
            is Probe.Refused -> if (exists) { if (request.wire !in blocks) locked.set(id) } else if (answer.code in UNSUPPORTED) unsupported += id
            else -> {}
        }
        silent = if (answer == Probe.Silent) silent + 1 else 0
        if (answer != Probe.Silent) heard = true
        if (exists && full == null && wide && walks.isEmpty()) {
            walks += Walk(id + 1, 1)
            walks += Walk(id - 1, -1)
        }
        if (!hits.isEmpty() || before.end == SearchEnd.Complete) return
        if (unsupported.size >= ENOUGH) finish(SearchEnd.NotOffered)
        // Some ECUs ignore what they do not have. A full check goes on, because the driver asked for all of it.
        else if (full == null && !heard && silent >= MUTE) finish(SearchEnd.Silent)
    }

    private fun finish(reason: SearchEnd) {
        end = reason
        over = true
    }

    private fun Walk.move(hit: Boolean) {
        at += step
        misses = if (hit) 0 else misses + 1
    }

    private val wide get() = service == WIDE

    companion object {
        const val WIDE = 0x22
        val services = listOf(0x21, WIDE)
        private const val NEAR = 8
        private const val ENOUGH = 3
        private const val MUTE = 16
        // "Service not supported", for good or in this session.
        private val UNSUPPORTED = setOf(0x11, 0x7F)
        // The block exists, but not now or not for everyone. It is never unlocked.
        private val LOCKED = setOf(0x22, 0x33)

        // Service 22 has 65,536 IDs, which take hours. So the standard readings under new numbers come first, then the
        // start of each group, then every sixteenth ID.
        internal fun quickIds(service: Int): IntArray = (if (service != WIDE) (0..0xFF).toList() else
            MeasurementCatalogue.standard.pids.sorted().map { STANDARD + it } +
                (0..0xFF).flatMap { group -> listOf(0x00, 0x01, 0x10).map { group * 0x100 + it } } + (0..0xFFFF step 0x10))
            .distinct().filter { permitted(service)[it] }.toIntArray()

        // ISO 14229 puts the standard readings here again.
        const val STANDARD = 0xF400
    }
}

private val narrowIds by lazy { permittedIds(0x21) }
private val wideIds by lazy { permittedIds(BlockCourse.WIDE) }
private fun permittedIds(service: Int) = BitSet().apply { for (id in 0..lastId(service)) if (ManufacturerReads.permits(RequestItem(service, id))) set(id) }
private fun permitted(service: Int) = if (service == BlockCourse.WIDE) wideIds else narrowIds
private fun BlockSearch.open(check: FullCheck): BitSet = (permitted(service).clone() as BitSet).apply {
    clear(0, check.from)
    if (!check.again) andNot(tried.bits())
}

fun lastId(service: Int) = if (service == BlockCourse.WIDE) 0xFFFF else 0xFF

// Without the identity blocks, which are never asked here. The first use takes a moment, so keep it away from the UI thread.
fun idCount(service: Int): Int = permitted(service).cardinality()

fun BlockSearch.toAsk(check: FullCheck): Int = open(check).cardinality()

// About how long that takes with the road speed asked in between. Six requests a second were measured with a good adapter.
fun usualScanMs(requests: Int): Long = requests * 1_100L / 6

// The standard reading that a block repeats under a new number. Null for all others.
fun standardOf(request: RequestItem): Int? =
    (request.item - BlockCourse.STANDARD).takeIf { request.service == BlockCourse.WIDE && it in 0..0xFF }

package com.avirup.elmobd.engine

import com.avirup.elmobd.core.ManufacturerReads
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.FoundBlock
import com.avirup.elmobd.vehicles.SearchEnd

// What an ECU said about one ID.
internal sealed interface Probe {
    class Block(val bytes: Int) : Probe
    class Refused(val code: Int) : Probe
    data object Silent : Probe
    data object Damaged : Probe
}

// Which IDs of one service of one ECU are tried, and in which order. It knows nothing of the connection.
internal class BlockCourse(before: BlockSearch) {
    private val ecu = before.ecu
    private val service = before.service
    private val ids = idsOf(service)
    private var index = before.next.coerceAtMost(ids.size)
    private val blocks = before.blocks.associate { it.request to it.bytes }.toMutableMap()
    private var locked = before.locked
    private var end: SearchEnd? = null
    // Whether an ID exists. Only of this run.
    private val tried = mutableMapOf<Int, Boolean>()
    private val walks = ArrayDeque<Walk>()
    private var silent = 0
    private var heard = false
    private val unsupported = mutableSetOf<Int>()

    // Blocks lie in groups, so the neighbours of one that exists are tried in both directions.
    private class Walk(var at: Int, val step: Int) { var misses = 0 }

    val total get() = ids.size
    val asked get() = index
    val found get() = blocks.size
    // Neighbours that were not all tried are tried again next time.
    val search get() = BlockSearch(ecu, service, if (end != null) ids.size else if (walks.isEmpty()) index else index - 1,
        blocks.map { FoundBlock(it.key, it.value) }.sortedBy { it.request }, locked, end)

    // Null at the end.
    fun next(): RequestItem? {
        if (end != null) return null
        while (walks.isNotEmpty()) {
            val walk = walks.first()
            val here = tried[walk.at]
            if (walk.misses >= NEAR || walk.at !in 0..last || !allowed(walk.at)) walks.removeFirst()
            else if (here == null) return RequestItem(service, walk.at)
            else walk.move(here)
        }
        while (index < ids.size) {
            if (ids[index] !in tried) return RequestItem(service, ids[index])
            index++
        }
        end = SearchEnd.Complete
        return null
    }

    fun take(request: RequestItem, answer: Probe) {
        val id = request.item
        val exists = answer is Probe.Block || answer is Probe.Refused && answer.code in LOCKED
        tried[id] = exists
        val walking = walks.isNotEmpty()
        if (!walking) index++
        when (answer) {
            is Probe.Block -> if (answer.bytes > 0) blocks[request.wire] = answer.bytes
            is Probe.Refused -> if (exists) locked++ else if (answer.code in UNSUPPORTED) unsupported += id
            else -> {}
        }
        silent = if (answer == Probe.Silent) silent + 1 else 0
        if (answer != Probe.Silent) heard = true
        if (exists && !walking && wide) {
            walks += Walk(id + 1, 1)
            walks += Walk(id - 1, -1)
        }
        if (blocks.isEmpty() && locked == 0) {
            if (unsupported.size >= ENOUGH) end = SearchEnd.NotOffered
            else if (!heard && silent >= MUTE) end = SearchEnd.Silent
        }
    }

    private fun Walk.move(hit: Boolean) {
        at += step
        misses = if (hit) 0 else misses + 1
    }

    private val wide get() = service == WIDE
    private val last get() = if (wide) 0xFFFF else 0xFF
    private fun allowed(id: Int) = ManufacturerReads.permits(RequestItem(service, id))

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

        // Service 22 has 65,536 IDs, which would take hours. So the standard readings under new numbers come first, then
        // the start of each group, then every sixteenth ID.
        internal fun idsOf(service: Int): List<Int> = (if (service != WIDE) (0..0xFF).toList() else
            MeasurementCatalogue.standard.pids.sorted().map { STANDARD + it } +
                (0..0xFF).flatMap { group -> listOf(0x00, 0x01, 0x10).map { group * 0x100 + it } } + (0..0xFFFF step 0x10))
            .distinct().filter { ManufacturerReads.permits(RequestItem(service, it)) }

        // ISO 14229 puts the standard readings here again.
        const val STANDARD = 0xF400
    }
}

// The standard reading that a block repeats under a new number. Null for all others.
fun standardOf(request: RequestItem): Int? =
    (request.item - BlockCourse.STANDARD).takeIf { request.service == BlockCourse.WIDE && it in 0..0xFF }

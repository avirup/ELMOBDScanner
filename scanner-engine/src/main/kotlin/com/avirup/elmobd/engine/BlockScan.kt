package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.vehicles.BlockSearch

// "asked" of "total" counts the IDs of this ECU and service. "leftMs" is null until the pace is known. "now" is the block
// that a full check asks for, and null in the quick search.
data class BlockScanView(val ecu: String, val service: Int, val asked: Int, val total: Int, val found: Int, val leftMs: Long? = null, val now: String? = null)

enum class BlockScanEnd(val label: String?) {
    Complete(null), Stopped("Stopped. It goes on from here next time."), Moving("The car moved. Go on when it stands."),
    NoSpeed("The car does not report its road speed, so the app cannot tell that it stands."),
    Unreliable("Too many replies were damaged. This adapter may be too simple for long blocks."),
    Silent("The car stopped answering. What was found is kept."), Lost("The connection was lost. What was found is kept."),
    NotSaved("The result could not be saved.")
}

// Looks for blocks that no vehicle file lists, by asking for one after the other. Only permitted reads, and only while the
// car stands. The caller holds the connection for it alone.
internal class BlockScan(private val session: ScannerSession, private val protocol: Protocol, private val stopped: () -> Boolean,
                         private val show: (BlockScanView) -> Unit, private val save: suspend (BlockSearch) -> Boolean) {
    private var end: BlockScanEnd? = null
    private var requests = 0
    private var damaged = 0
    private var speedless = 0

    // Without "full" it is the quick search, which leaves out what it already finished.
    suspend fun run(searches: List<BlockSearch>, full: FullCheck? = null): BlockScanEnd {
        for (search in searches) if (full != null || search.end == null) {
            search(BlockCourse(search, full), full != null)
            if (end != null) break
        }
        return end ?: BlockScanEnd.Complete
    }

    private suspend fun search(course: BlockCourse, full: Boolean) {
        val began = session.elapsed
        var done = 0
        var now: String? = null
        fun view() = BlockScanView(course.ecu, course.service, course.asked, course.total, course.found,
            if (done < 20) null else (session.elapsed - began).inWholeMilliseconds * course.left / done, now)
        show(view())
        while (end == null) {
            if (requests % CHECK == 0) standing()
            if (over()) break
            val request = course.next() ?: break
            if (full) now = request.wire
            val answer = probe(course.ecu, request) ?: break
            course.take(request, answer)
            done++
            damaged = if (answer == Probe.Damaged) damaged + 1 else 0
            if (damaged >= LIMIT) end = BlockScanEnd.Unreliable
            show(view())
            if (++requests % SAVE == 0 && !save(course.search)) end = BlockScanEnd.NotSaved
        }
        if (!save(course.search) && end == null) end = BlockScanEnd.NotSaved
    }

    // Asked twice when nothing usable came. Null when the scan is over.
    private suspend fun probe(ecu: String, request: RequestItem): Probe? {
        var last: Probe = Probe.Damaged
        repeat(2) {
            if (over()) return null
            val result = ask(ObdCommands.unknown(protocol, ecu, request))
            if (end != null) return null
            val exchange = result?.exchange ?: return@repeat
            val answer = exchange.car?.answers.orEmpty().find { it.ecu == ecu }
            last = when {
                answer is EcuAnswer.Data && answer.complete && exchange.reply.error == null -> return Probe.Block(answer.value.values.single().size)
                // Too busy says nothing about the block.
                answer is EcuAnswer.Refused && answer.code != 0x21 -> return Probe.Refused(answer.code)
                answer == null && (exchange.reply.lines.isEmpty() || exchange.reply.error == AdapterError.NoData) -> Probe.Silent
                else -> Probe.Damaged
            }
            // Asking again would double the time for an ECU that ignores what it does not know.
            if (last == Probe.Silent) return last
        }
        return last
    }

    // Any ECU may say it. A missing speed is not zero.
    private suspend fun standing() {
        if (over()) return
        val layout = MeasurementCatalogue.standard.layouts.getValue(SPEED)
        val speeds = ask(ObdCommands.readings(listOf(SPEED)))?.exchange?.car?.answers.orEmpty()
            .mapNotNull { (it as? EcuAnswer.Data)?.value?.get(SPEED) }.flatMap { layout.values(it).values }.filterIsInstance<MeasuredValue.Number>().map { it.value }
        speedless = if (speeds.isEmpty()) speedless + 1 else 0
        if (speeds.any { it > 0 }) end = BlockScanEnd.Moving
        // Right at the start it must be known.
        else if (speeds.isEmpty() && end == null) if (speedless >= 3) end = BlockScanEnd.NoSpeed else standing()
    }

    private suspend fun <T> ask(command: ReadCommand<T>): ExchangeResult.Replied<T>? = when (val result = session.ask(command, Lane.Diagnostics)) {
        is ExchangeResult.Replied -> result
        is ExchangeResult.LinkLost, is ExchangeResult.TimedOut -> null.also { end = BlockScanEnd.Lost }
        ExchangeResult.NoCar -> null.also { end = BlockScanEnd.Silent }
        ExchangeResult.Restarted, ExchangeResult.Unavailable, ExchangeResult.Impossible -> null
    }

    private fun over(): Boolean {
        val car = session.car.value
        if (end == null) end = when {
            stopped() -> BlockScanEnd.Stopped
            session.lost.isCompleted -> BlockScanEnd.Lost
            car !is CarState.Answering && car !is CarState.Searching -> BlockScanEnd.Silent
            else -> null
        }
        return end != null
    }

    private companion object {
        const val SPEED = 0x0D
        // Often enough to notice within two or three seconds.
        const val CHECK = 10
        const val SAVE = 40
        const val LIMIT = 10
    }
}

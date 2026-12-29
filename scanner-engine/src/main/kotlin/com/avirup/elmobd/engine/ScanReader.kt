package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterError
import com.avirup.elmobd.core.DiagnosticCommands
import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.EcuInfo
import com.avirup.elmobd.core.FaultCode
import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.Readiness
import com.avirup.elmobd.core.SupportBitmap

// In this order. What matters most comes first, in case the scan ends early.
enum class ScanStage(val label: String) {
    Checks("Warning light and emission checks"), Codes("Fault codes"), Freeze("Freeze frame"), Info("ECU information"), Tests("Test results")
}

// The car as discovery left it. A scan can only start on a car that answers.
internal class ScanTarget(val link: TripLink, val found: DiscoveryResult)

// Reads one car from start to end. Each reply is added to the result at once, so a scan that ends early keeps it.
internal class ScanReader(private val target: ScanTarget, private val stopped: () -> Boolean,
                          private val show: (ScanStage, List<EcuScan>) -> Unit) {
    // The best answer of one ECU. "refused" means that it will never answer this, "broken" that a part of its
    // answer is missing. A refusal for now is neither.
    private class Got(val data: List<Int>? = null, val refused: Boolean = false, val broken: Boolean = false) {
        val valid get() = data?.takeUnless { broken }
        val complete get() = valid != null
        val settled get() = complete || refused
        private val rank get() = if (complete) 4 else if (data != null) 3 else if (broken) 2 else if (refused) 1 else 0
        fun beats(old: Got?) = old == null || rank > old.rank ||
            rank == old.rank && data.orEmpty().size > old.data.orEmpty().size
    }

    private val session = target.link.session
    private val ecus = linkedMapOf<String, EcuScan>()
    private var stage = ScanStage.entries.first()
    private var end: ScanEnd? = null

    val result: List<EcuScan> get() = ecus.values.toList()

    suspend fun run(): ScanEnd {
        val heard = target.found.ecus.sortedBy { it != target.link.mainEcu }
        for (ecu in heard) ecus[ecu] = EcuScan(ecu, calibrations = target.found.identity.calibrationsByEcu[ecu].orEmpty())
        for (next in ScanStage.entries) {
            stage = next
            show(stage, result)
            when (next) {
                ScanStage.Checks -> checks()
                ScanStage.Codes -> codes()
                ScanStage.Freeze -> freeze()
                ScanStage.Info -> info()
                ScanStage.Tests -> tests()
            }
            if (end != null) break
        }
        return end ?: ScanEnd.Complete
    }

    private suspend fun checks() {
        read(ObdCommands.readings(listOf(Readiness.PID)), ecus.keys.toSet()) { ecu, bytes ->
            ecu.copy(readiness = bytes)
        }
    }

    private suspend fun codes() {
        for (kind in FaultKind.entries) for ((ecu, got) in ask(DiagnosticCommands.faultCodes(kind), ecus.keys.toSet())) change(ecu) {
            if (got.refused) it.copy(refused = it.refused + kind)
            else if (got.data == null && !got.broken) it
            else it.copy(faults = it.faults + (kind to FaultList(got.data?.let(FaultCode::list).orEmpty(), got.complete)))
        }
    }

    private suspend fun freeze() {
        val likely = ecus.values.filter { it.faults[FaultKind.Stored]?.codes.orEmpty().isNotEmpty() }.map { it.ecu }.toSet()
        for ((ecu, got) in ask(DiagnosticCommands.freezeCause, likely)) {
            // Zeros mean that this ECU keeps no freeze frame.
            val code = got.valid?.let(FaultCode::list)?.firstOrNull() ?: continue
            if (ecu in ecus) change(ecu) { it.copy(freezeCode = code) }
        }
        val owners = ecus.values.filter { it.freezeCode != null }.map { it.ecu }.toSet()
        if (owners.isEmpty()) return
        val offers = pages(owners) { DiagnosticCommands.freezePage(it) }.filterKeys { it in owners }
        for (pid in MeasurementCatalogue.standard.pids.sorted()) {
            val having = offers.filterValues { pid in it }.keys
            if (pid == Readiness.PID || having.isEmpty()) continue
            read(DiagnosticCommands.freezeReading(pid), having) { ecu, bytes ->
                ecu.copy(freeze = ecu.freeze + (pid to bytes))
            }
        }
    }

    // Many cars do not answer these, so silence is not asked twice.
    private suspend fun info() {
        read(ObdCommands.ecuName) { ecu, bytes -> ecu.copy(name = EcuInfo.name(bytes)) }
        read(ObdCommands.verification) { ecu, bytes -> ecu.copy(verification = EcuInfo.verification(bytes)) }
    }

    private suspend fun tests() {
        if ((session.car.value as? CarState.Answering)?.protocol?.isCan != true) return
        val offers = pages(emptySet()) { DiagnosticCommands.monitorPage(it) }
        for (id in offers.values.flatten().distinct().sorted())
            read(DiagnosticCommands.monitor(id), offers.filterValues { id in it }.keys) { ecu, bytes ->
                ecu.copy(monitors = ecu.monitors + (id to bytes))
            }
    }

    // Only fault lists can retain partial data.
    private suspend fun read(command: ReadCommand<*>, expected: Set<String> = emptySet(),
                             update: (EcuScan, List<Int>) -> EcuScan) {
        for ((ecu, got) in ask(command, expected)) {
            val bytes = got.valid ?: continue
            if (ecu in expected.ifEmpty { ecus.keys }) change(ecu) { update(it, bytes) }
        }
    }

    // What each ECU offers, following its list from page to page.
    private suspend fun pages(expected: Set<String>, command: (Int) -> ReadCommand<*>): Map<String, Set<Int>> {
        val offers = mutableMapOf<String, Set<Int>>()
        var asked = expected
        var page: Int? = 0
        while (page != null) {
            val number: Int = page
            val lists = mutableMapOf<String, SupportBitmap>()
            for ((ecu, got) in ask(command(number), asked))
                if (ecu in ecus) got.valid?.let { lists[ecu] = SupportBitmap(number, it) }
            for ((ecu, list) in lists) offers[ecu] = offers[ecu].orEmpty() + list.pids
            asked = lists.filterValues { it.nextPage != null }.keys.toSet()
            page = lists.values.firstNotNullOfOrNull { it.nextPage }
        }
        return offers
    }

    private fun change(ecu: String, edit: (EcuScan) -> EcuScan) {
        ecus[ecu] = edit(ecus[ecu] ?: EcuScan(ecu))
        show(stage, result)
    }

    // Asks once more when an expected ECU is missing or an answer is damaged. The better answer of each ECU counts.
    private suspend fun ask(command: ReadCommand<*>, expected: Set<String>): Map<String, Got> {
        val best = linkedMapOf<String, Got>()
        repeat(TRIES) {
            if (over()) return best
            when (val result = session.ask(command, Lane.Diagnostics)) {
                is ExchangeResult.LinkLost, is ExchangeResult.TimedOut -> end = ScanEnd.Lost
                ExchangeResult.NoCar -> end = ScanEnd.Silent
                // The adapter restarted. The next request prepares it again.
                ExchangeResult.Restarted, ExchangeResult.Unavailable, ExchangeResult.Impossible -> {}
                is ExchangeResult.Replied -> {
                    val reply = result.exchange.reply
                    val answers = result.exchange.car?.answers.orEmpty()
                    // A damaged address can leave no identifiable source. Only silence permits a PID 01 fallback.
                    if (answers.isEmpty() && reply.lines.isNotEmpty() && reply.error != AdapterError.NoData) {
                        for (ecu in expected) best.putIfAbsent(ecu, Got(broken = true))
                    }
                    for (answer in answers) {
                        val got = got(answer, reply.error != null)
                        if (got.beats(best[answer.ecu])) best[answer.ecu] = got
                    }
                }
            }
            if (end != null || (best.values.all { it.settled } && expected.all { it in best })) return best
        }
        return best
    }

    private fun got(answer: EcuAnswer<Map<Int, List<Int>>>, flawed: Boolean): Got = when (answer) {
        is EcuAnswer.Data -> Got(answer.value.values.single(), broken = flawed || !answer.complete)
        is EcuAnswer.Refused -> Got(refused = answer.permanent && !flawed, broken = flawed)
        else -> Got(broken = true)
    }

    // Checked before every request. A search is part of getting an adapter going again after a restart.
    private fun over(): Boolean {
        val car = session.car.value
        if (end == null) end = when {
            stopped() -> ScanEnd.Stopped
            session.lost.isCompleted -> ScanEnd.Lost
            session.vehicle !== target.link.vehicle -> ScanEnd.Changed
            car !is CarState.Answering && car !is CarState.Searching -> ScanEnd.Silent
            else -> null
        }
        return end != null
    }

    private companion object { const val TRIES = 2 }
}

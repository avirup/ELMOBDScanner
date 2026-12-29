package com.avirup.elmobd.engine

import com.avirup.elmobd.core.FaultCode
import com.avirup.elmobd.core.MeasurementCatalogue
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// "ready" means that a car answers and discovery has finished. "scan" grows while a scan runs, and is null otherwise.
data class ScanState(val ready: Boolean = false, val stage: ScanStage? = null, val scan: DiagnosticScan? = null,
                     val localScanId: String? = null, val stopping: Boolean = false, val message: String? = null) {
    val running get() = scan != null
}

// Runs one diagnostic scan at a time and keeps the finished ones. While it runs, no trip can start and nothing else
// is asked. It belongs to the app, so leaving the screen does not end it.
class DiagnosticSession internal constructor(private val scope: CoroutineScope, private val io: CoroutineDispatcher,
                                             private val trip: TripSession, private val store: ScanStore?, private val now: () -> Long) {
    private val status = MutableStateFlow(ScanState())
    private val finished = MutableStateFlow<List<DiagnosticScan>?>(null)
    private var target: ScanTarget? = null
    @Volatile private var stopping = false

    val state: StateFlow<ScanState> = status.asStateFlow()
    // The newest first. Null until they were read.
    val scans: StateFlow<List<DiagnosticScan>?> = finished.asStateFlow()

    init {
        scope.launch(io) {
            // The screen needs these words at once, and must not read a file itself.
            FaultCode.description("P0300")
            MeasurementCatalogue.standard
            val saved = try {
                store?.load().orEmpty()
            } catch (_: IOException) {
                status.update { it.copy(message = "Saved scans could not be read") }
                emptyList()
            }
            // A scan can have finished in the meantime.
            finished.update { early -> (early.orEmpty() + saved).distinctBy { it.id }.sortedByDescending { it.at } }
        }
    }

    // Called with the same moments as TripSession.ready.
    @Synchronized internal fun ready(next: ScanTarget?) {
        val same = next != null && next.link.vehicle === target?.link?.vehicle
        target = next
        status.update { it.copy(ready = next?.link?.live() == true, localScanId = if (same) it.localScanId else null) }
    }

    // False while a trip runs or recovers, or without a car.
    @Synchronized fun start(): Boolean {
        val next = target ?: return false
        if (status.value.running || !next.link.live() || !trip.hold()) return false
        stopping = false
        val link = next.link
        val protocol = (link.session.car.value as? CarState.Answering)?.protocol?.code
        val first = DiagnosticScan(UUID.randomUUID().toString(), now(), link.carId, link.name, protocol)
        status.update { it.copy(stage = ScanStage.entries.first(), scan = first, stopping = false, message = null) }
        scope.launch { run(next, first) }
        return true
    }

    // The request on its way is finished first, because its reply could answer the next one.
    @Synchronized fun stop() {
        if (!status.value.running) return
        stopping = true
        status.update { it.copy(stopping = true) }
    }

    fun delete(id: String) {
        scope.launch(io) {
            try {
                store?.delete(id)
                finished.update { all -> all?.filter { it.id != id } }
            } catch (_: IOException) {
                status.update { it.copy(message = "The scan could not be deleted") }
            }
        }
    }

    private suspend fun run(target: ScanTarget, first: DiagnosticScan) {
        var message: String? = null
        val reader = ScanReader(target, { stopping }) { stage, ecus ->
            status.update { it.copy(stage = stage, scan = first.copy(ecus = ecus)) }
        }
        try {
            val end = try {
                target.link.session.exclusively { reader.run() }
            } finally {
                trip.release()
            }
            val scan = first.copy(ecus = reader.result, end = end)
            if (scan.hasResult) {
                finished.update { (listOf(scan) + it.orEmpty()).sortedByDescending { each -> each.at } }
                synchronized(this) {
                    if (scan.carId == null && this.target?.link?.vehicle === target.link.vehicle)
                        status.update { it.copy(localScanId = scan.id) }
                }
                try {
                    withContext(io) { store?.save(scan) }
                } catch (_: IOException) {
                    message = "This scan could not be saved. It is gone when the app closes."
                }
            } else message = if (end == ScanEnd.Complete) "The car answered none of the questions" else "${end.label}. Nothing was read"
        } finally {
            status.update { it.copy(stage = null, scan = null, stopping = false, message = message) }
        }
    }
}

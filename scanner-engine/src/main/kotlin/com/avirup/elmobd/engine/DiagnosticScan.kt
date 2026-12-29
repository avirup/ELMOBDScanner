package com.avirup.elmobd.engine

import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.core.Readiness

enum class ScanEnd(val label: String) {
    Complete("Complete"), Stopped("Stopped by you"), Lost("Connection lost"), Silent("The car stopped answering"), Changed("Different car")
}

// "complete" is false when a part was damaged or cut. Codes that were read still count.
data class FaultList(val codes: List<String>, val complete: Boolean)

// What one ECU said. Bytes are kept as they came and turned into values when shown, so a corrected formula also
// corrects old scans. Whatever is missing was not answered, which never means "none".
data class EcuScan(
    val ecu: String,
    val faults: Map<FaultKind, FaultList> = emptyMap(),
    // Lists that this ECU says it does not have.
    val refused: Set<FaultKind> = emptySet(),
    // The four bytes of PID 01.
    val readiness: List<Int>? = null,
    // The first freeze frame: the code that caused it, and the bytes of each standard reading.
    val freezeCode: String? = null, val freeze: Map<Int, List<Int>> = emptyMap(),
    // The bytes of each of the car's own tests, only on CAN.
    val monitors: Map<Int, List<Int>> = emptyMap(),
    val calibrations: Set<String> = emptySet(), val verification: List<String> = emptyList(), val name: String? = null
) {
    val status = readiness?.let(::Readiness)

    // Whether the whole list is known. The ECU also counts its stored codes, which shows a lost line of an older car.
    // Older cars may stay silent when there are none, and then the count is the answer.
    fun knows(kind: FaultKind): Boolean {
        val count = if (kind == FaultKind.Stored) status?.count else null
        val list = faults[kind] ?: return count == 0
        return list.complete && (count == null || count <= list.codes.size)
    }

    fun missing(kind: FaultKind) = !knows(kind) && kind !in refused

    fun kindsOf(code: String): Set<FaultKind> = faults.filterValues { code in it.codes }.keys
}

data class FoundCode(val code: String, val ecu: String, val kinds: Set<FaultKind>)

enum class ScanVerdict { Codes, Incomplete, LightOnly, NoCodes }

// One scan of one car. Holds no VIN. "end" is null while it runs.
data class DiagnosticScan(
    val id: String, val at: Long, val carId: String?, val name: String, val protocol: Char?,
    val ecus: List<EcuScan> = emptyList(), val end: ScanEnd? = null
) {
    val codes: List<FoundCode> get() = ecus.flatMap { ecu ->
        ecu.faults.values.flatMap { it.codes }.distinct().map { FoundCode(it, ecu.ecu, ecu.kindsOf(it)) }
    }

    // The lists that every ECU gave in full.
    val known: List<FaultKind> get() = FaultKind.entries.filter { kind -> ecus.isNotEmpty() && ecus.all { it.knows(kind) } }

    // Lists that some ECU did not give in full, although it never said that it does not have them.
    val unread: List<FaultKind> get() = FaultKind.entries.filter { kind -> ecus.isEmpty() || ecus.any { it.missing(kind) } }

    // Enough was read to say that there are no stored codes. Pending and permanent lists may be missing, because many
    // cars do not have them. The headline then says "stored". A damaged list always counts as incomplete.
    val whole: Boolean get() = end == ScanEnd.Complete && FaultKind.Stored in known &&
        ecus.all { ecu -> ecu.faults.values.all { it.complete } }

    // Null when an ECU did not say.
    val light: Boolean? get() {
        val said = ecus.map { ecu -> ecu.status?.warningLight }
        return if (true in said) true else if (said.isEmpty() || null in said) null else false
    }

    val verdict: ScanVerdict get() = when {
        codes.isNotEmpty() -> ScanVerdict.Codes
        !whole -> ScanVerdict.Incomplete
        light == true -> ScanVerdict.LightOnly
        else -> ScanVerdict.NoCodes
    }

    // Whether anything worth keeping was read.
    val hasResult: Boolean get() = ecus.any {
        // Calibration IDs came from discovery before this scan.
        it.faults.isNotEmpty() || it.refused.isNotEmpty() || it.readiness != null ||
            it.freezeCode != null || it.freeze.isNotEmpty() || it.monitors.isNotEmpty() ||
            it.name != null || it.verification.isNotEmpty()
    }
}

// The scan to compare with: the last one before it of the same car that ran to its end. Null for a car that is not saved.
fun List<DiagnosticScan>.before(scan: DiagnosticScan): DiagnosticScan? = if (scan.carId == null) null else
    filter { it.carId == scan.carId && it.at < scan.at && it.end == ScanEnd.Complete }.maxByOrNull { it.at }

// Every call runs away from the UI thread. All may throw IOException.
interface ScanStore {
    fun load(): List<DiagnosticScan>
    fun save(scan: DiagnosticScan)
    fun delete(id: String)
}

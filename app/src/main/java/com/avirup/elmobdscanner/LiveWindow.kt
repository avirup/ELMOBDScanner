package com.avirup.elmobdscanner

import androidx.compose.runtime.*
import kotlin.math.abs

internal data class TrendPoint(val ms: Long, val value: Double)
internal data class Signal(
    val name: String, val unit: String = "", val current: String = "—",
    val low: Double? = null, val high: Double? = null,
    val points: List<TrendPoint> = emptyList(), val updated: Long = 0L, val source: String? = null,
    val count: Long = 0, val average: Double? = null, val issue: String? = null, val expiryLimit: Long = Long.MAX_VALUE
) {
    fun status(now: Long, expiry: Long): String? = when {
        updated == 0L -> "Waiting"
        issue != null -> issue
        now - updated > minOf(expiry,expiryLimit) -> "Stale"
        current == "—" -> "Unavailable"
        else -> null
    }

    fun sample(reading: Reading?, ms: Long, id: String): Signal {
        val valid = reading?.takeIf {
            val qualityOK = if (id in calculated) it.quality == "derived" else it.quality == "valid"
            qualityOK && (outputs[id]?.type != ValueType.Numeric || it.value.toDoubleOrNull()?.isFinite() == true)
        }
        val n = valid?.value?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val history = points.dropWhile { ms - it.ms > 60000 }.takeLast(1199)
        val problem = when {
            reading == null -> "Ambiguous"
            valid != null -> null
            reading.quality == "NO DATA" -> "No data"
            reading.quality == "Unavailable" -> "Unavailable"
            else -> "Read failed"
        }
        return copy(
            source = valid?.source ?: source, updated = ms, unit = valid?.unit ?: unit,
            expiryLimit = Long.MAX_VALUE,
            current = valid?.value ?: "—", issue = problem,
            low = if (n == null) low else minOf(low ?: n, n),
            high = if (n == null) high else maxOf(high ?: n, n),
            count = if (n == null) count else count+1,
            average = if (n == null) average else if (average == null) n else average+(n-average)/(count+1),
            points = if (n == null) history else history + TrendPoint(ms,n)
        )
    }
}

// Each speed observation needs its own nearby RPM reading. A shifted or
// disengaged clutch must not leave a previously inferred gear on screen.
internal fun confirmedGear(rpm: Signal?, speed: Signal?, ratios: List<Double>, now: Long): Int? {
    if (rpm == null || speed == null || rpm.source != speed.source ||
        rpm.status(now,2000) != null || speed.status(now,2000) != null) return null
    val samples = speed.points.takeLast(2)
    if (samples.size != 2 || now-samples.first().ms > 4000) return null
    val current = matchedGear(rpm.current.toDoubleOrNull() ?: return null,
        speed.current.toDoubleOrNull() ?: return null,ratios) ?: return null
    var last = Long.MAX_VALUE
    for (point in samples.asReversed()) {
        val paired = rpm.points.asReversed().asSequence().takeWhile { it.ms >= point.ms-800 }
            .filter { it.ms < last }.minByOrNull { abs(it.ms-point.ms) } ?: return null
        if (abs(paired.ms-point.ms)>800 || matchedGear(paired.value,point.value,ratios) != current) return null
        last = paired.ms
    }
    return current
}

// The window is shared across screens. Display animation never feeds into it.
internal class LiveWindow {
    val signals = mutableStateMapOf<String, Signal>()
    var raw by mutableStateOf<List<Transaction>>(emptyList())
        private set
    var ratios by mutableStateOf(emptyList<Double>())
        private set
    fun calibrate(values: List<Double>) {
        if (ratios != values) {
            ratios = values
            signals.remove("GEAR")
        }
    }

    private var derived = DerivedStream()
    fun clear() {
        derived = DerivedStream()
        signals.clear()
        raw = emptyList()
    }

    fun startTrip() {
        endTrip()
        signals.remove("GEAR")
        // Keep the last genuine value until the first trip sample arrives.
        for ((id,s) in signals.toMap()) if (id !in snapshotCommands)
            signals[id] = s.copy(low=null,high=null,count=0,average=null,points=emptyList())
    }

    fun endTrip() {
        signals.filterValues { it.source?.startsWith("Approved ")==true }.keys.forEach(signals::remove)
        derived = DerivedStream()
        tripOnly.forEach(signals::remove)
        signals.remove("ECON")
    }

    fun finishDiagnostics() {
        // Keep the raw transcript for Scanner tools. Diagnostic test traffic
        // must not seed live statistics or the next dashboard.
        signals.clear()
        derived = DerivedStream()
    }

    fun preview(tx: Transaction) {
        accept(tx)
        derived.process(tx,false).forEach(::accept)
    }

    fun withdraw(field: KnowledgeField) {
        val pid = field.reference?.pid ?: return
        if (signals[pid]?.source=="Approved "+field.key) signals.remove(pid)
    }

    fun approved(tx: Transaction, expiry: Long) {
        val old=signals[tx.command]
        if (old!=null && old.source?.startsWith("Approved ")!=true &&
            old.status(tx.endMs,measurements.getValue(tx.command).expiryMs)==null) return
        val sample=tx.samples.single()
        signals[tx.command]=(old?.takeIf { it.source==sample.source } ?: Signal(sample.signal))
            .sample(sample,tx.endMs,tx.command).copy(expiryLimit=expiry)
    }

    fun alternative(tx: Transaction) {
        val last = signals[tx.command]
        if (last != null && last.status(tx.endMs,measurements.getValue(tx.command).expiryMs) == null) return
        accept(tx, false)
    }

    fun accept(tx: Transaction) = accept(tx, tx.command !in calculated)

    private fun accept(tx: Transaction, keepRaw: Boolean) {
        if (keepRaw) raw = listOf(tx) + raw.take(99)
        val cmd = tx.command
        val definition = outputs[cmd]?.takeIf { it.confidence.displayable } ?: return
        val singleSource = tx.samples.map { it.source }.distinct().size == 1
        for (index in 0 until definition.fields) {
            val sample = tx.samples.getOrNull(index)?.takeIf { singleSource }
            val id = if (index == 0) cmd else "$cmd.$index"
            val old = signals[id]?.takeIf { sample?.quality != "valid" || it.source == sample.source }
                ?: Signal(signalName(id))
            signals[id] = old.sample(sample,tx.endMs,id)
        }
        if (ratios.isNotEmpty() && (cmd == "010C" || cmd == "010D")) {
            val speed = signals["010D"]
            val rpm = signals["010C"]
            val gear = confirmedGear(rpm,speed,ratios,tx.endMs)
            val old = signals["GEAR"] ?: Signal("Gear")
            val time = minOf(rpm?.updated ?: 0L,speed?.updated ?: 0L)
            if (gear == null) signals["GEAR"] = old.copy(current="—",updated=tx.endMs,issue="Unconfirmed")
            else if (old.current != gear.toString() || old.updated != time)
                signals["GEAR"] = old.sample(Reading("Gear","Calculated",gear.toString(),"","derived"),time,"GEAR")
        }
    }
}

internal fun signalName(id: String) = outputs[id]?.label ?: id

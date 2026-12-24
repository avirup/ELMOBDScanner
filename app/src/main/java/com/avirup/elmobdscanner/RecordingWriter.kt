package com.avirup.elmobdscanner

import java.io.Closeable
import java.io.File
import java.io.IOException

// Confined to the capture worker. The primary file remains hidden until publication.
internal class RecordingWriter(
    private val logs: File, private val reports: File,
    private val clock: CaptureClock, options: CaptureOptions
) : Closeable {
    companion object {
        const val MIN_FREE_BYTES = 32L * 1024 * 1024
    }
    private val prefix = with(options) {
        val stamp = clock.origin.toString().replace(':', '-')
        val vehicle = if (phoneOnly) "Phone" else if (useEon) "Eon" else "OBD"
        "$vehicle-$stamp-${operation.suffix}" + operation.label.let { if (it.isBlank()) "" else "_$it" }
    }
    val file = File(logs, "$prefix.csv")
    val eventCsv = File(reports, "$prefix-events.csv")
    private val parts = listOf(file, eventCsv) + listOf("gps","accel","gyro").map { File(logs, "$prefix-$it.csv") } +
        listOf("blocks","pairs").map { File(reports, "$prefix-$it.csv") }
    private val streams = mutableListOf<Closeable>()
    private var closed = false
    val size get() = parts.sumOf { it.length() }
    val lowSpace get() = logs.usableSpace < MIN_FREE_BYTES
    val sensorPrefix get() = prefix

    fun create() {
        logs.mkdirs()
        if (lowSpace) throw IOException("Low storage")
        if (!file.createNewFile()) throw IOException("Recording name already in use")
    }

    fun open(phoneOnly: Boolean, options: String, cachedReadings: List<Transaction>, fuel: FuelEngine?): SessionCsv {
        val startUtc = clock.origin
        val startedAt = clock.startMs
        val writer = SessionCsv(file.bufferedWriter())
        streams.add(writer)
        writer.write(Transaction.HEADER)
        if (phoneOnly) Transaction("SESSION", startedAt, startedAt, "", listOf(
            Reading("Sensors","Phone",options,"","configuration")
        ), startUtc).appendTo(writer,"start")
        cachedReadings.forEach { cached ->
            // This is a start-of-trip metadata row, not a new ECU sample.
            cached.copy(startMs=startedAt,endMs=startedAt,utc=startUtc,
                raw="",samples=cached.samples.map {
                it.copy(quality="cached")
            }).appendTo(writer,"connection-snapshot")
        }
        if (fuel != null) Transaction("FUEL",startedAt,startedAt,"",listOf(
            Reading("Model settings", "Fuel", fuel.config.encode(), "", "configuration"),
            Reading("Calibration", "Fuel", fuel.config.status, "", "configuration"),
            Reading("VE percent", "Speed-density", number(fuel.config.ve), "%", "configuration"),
            Reading("Flow per injector", "Injector", fuel.config.flow?.let(::number).orEmpty(), "cc/min", "configuration"),
            Reading("Delay", "Injector", number(fuel.config.delay), "ms", "configuration"),
            Reading("Pulse scale", "Injector", number(fuel.config.scale), "ms/count", "configuration"),
            Reading("Correction", "Speed-density", number(fuel.config.airFactor), "x", "configuration"),
            Reading("Correction", "Injector", number(fuel.config.injectionFactor), "x", "configuration")
        ),startUtc).appendTo(writer,"fuel-v1")
        writer.flush()
        return writer
    }

    private fun sidecar(kind: String): java.io.Writer {
        reports.mkdirs()
        return File(reports, "$prefix-$kind.csv").bufferedWriter().also { streams.add(it) }
    }
    fun comparison() = ComparisonLog(sidecar("blocks"), sidecar("pairs"))
    fun blockLog() = BlockLog(sidecar("blocks"), sidecar("pairs"))

    fun report(text: String, suffix: String = ".txt") {
        reports.mkdirs()
        File(reports, prefix + suffix).writeText(text)
    }

    override fun close() {
        if (closed) return
        closed = true
        var error: Throwable? = null
        streams.forEach { runCatching { it.close() }.onFailure { failure -> error = failure } }
        error?.let { throw IOException("Could not close recording files", it) }
    }

    fun compress(cache: File): String {
        check(closed)
        return buildString {
            for (part in parts.filter { it.isMotionLog() && it.isFile }) {
                if (!runCatching { compressMotion(part, cache) }.getOrDefault(false))
                    append(" · kept ${part.nameWithoutExtension.substringAfterLast('-')} CSV")
            }
        }
    }
}

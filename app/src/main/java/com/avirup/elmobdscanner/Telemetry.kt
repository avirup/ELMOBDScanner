package com.avirup.elmobdscanner

import java.io.Writer
import java.time.Instant
import java.math.BigDecimal
import java.math.RoundingMode

internal data class Reading(
    val signal: String,
    val source: String,
    val value: String,
    val unit: String,
    val quality: String = "valid"
)

internal fun number(value: Double) = BigDecimal.valueOf(value)
    .setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

internal fun readings(command: String, raw: String): List<Reading> {
    val pid = command.takeIf { it.startsWith("01") }?.drop(2)?.toInt(16)
    val label = names[pid] ?: "Adapter voltage"
    val lines = raw.lines().map { it.trim().uppercase() }
    if (pid == null) {
        val volts = lines.firstOrNull { it.matches(Regex("""[0-9]{1,2}(\.[0-9]+)?\s*V""")) }
        if (volts != null) return listOf(Reading(label, "Adapter", volts.dropLast(1).trim(), "V"))
    } else {
        val size = when (pid) {
            0x01 -> 4
            0x03, 0x0C, 0x10, 0x14, 0x1F, 0x21, 0x31, 0x42, 0x43, 0x44, 0x5E -> 2
            else -> 1
        }
        val frames = lines.mapNotNull { frame(it, pid, size) }
        if (frames.isNotEmpty()) return frames.mapIndexed { index, frame ->
            val source = frame.source ?: "Unknown ${index + 1}"
            val a = frame.payload.take(2).toInt(16)
            val word = frame.payload.take(4).toInt(16)
            fun sample(n: Number, unit: String) = Reading(label, source, number(n.toDouble()), unit)
            val primary = when (pid) {
                0x01 -> Reading(label, source, "MIL ${if (a >= 128) "on" else "off"} · ${a and 127} codes", "")
                0x03 -> Reading(label, source, when (a) {
                    1 -> "Open loop · cold"
                    2 -> "Closed loop"
                    4 -> "Open loop · load or deceleration"
                    8 -> "Open loop · fault"
                    16 -> "Closed loop · fault"
                    else -> "Status 0x${hex(a)}"
                }, "")
                0x04, 0x11, 0x2E, 0x2F, 0x45, 0x49, 0x52 -> sample(a * 100.0 / 255, "%")
                0x05, 0x0F, 0x5C -> sample(a - 40, "°C")
                0x06, 0x07 -> sample((a - 128) * 100.0 / 128, "%")
                0x0A -> sample(a * 3, "kPa")
                0x0B, 0x33 -> sample(a, "kPa")
                0x0C -> sample(word / 4.0, "rpm")
                0x0D -> sample(a, "km/h")
                0x0E -> sample(a / 2.0 - 64, "°")
                0x10 -> sample(word / 100.0, "g/s")
                0x13 -> Reading(label, source, oxygenSensors(a), "")
                0x14 -> sample(a / 200.0, "V")
                0x1C -> Reading(label, source, compliance(a), "")
                0x1F -> sample(word, "s")
                0x30 -> sample(a, "cycles")
                0x21, 0x31 -> sample(word, "km")
                0x42 -> sample(word / 1000.0, "V")
                0x43 -> sample(word * 100.0 / 255, "%")
                0x44 -> sample(word / 32768.0, "ratio")
                0x51 -> sample(a, "fuel type code")
                0x5E -> sample(word / 20.0, "L/h")
                else -> Reading(label, source, "", "", "unknown PID")
            }
            val extra = when (pid) {
                0x01 -> Reading("Readiness since clear", source, readiness(frame.payload), "")
                0x14 -> {
                    val b = word and 255
                    if (b == 255) Reading("Oxygen B1S1 trim", source, "", "%", "Unavailable")
                    else sample((b - 128) * 100.0 / 128, "%").copy(signal = "Oxygen B1S1 trim")
                }
                else -> null
            }
            listOfNotNull(primary, extra)
        }.flatten()
    }
    val error = lines.firstOrNull {
        it in setOf("NO DATA", "STOPPED", "ERROR", "CAN ERROR", "UNABLE TO CONNECT", "?")
    } ?: "Invalid response"
    return listOf(Reading(label, if (pid == null) "Adapter" else "Unknown", "", "", error))
}

internal data class Transaction(
    val command: String, val startMs: Long, val endMs: Long,
    val raw: String, val samples: List<Reading>, val utc: Instant = Instant.now()
) {
    fun appendTo(writer: Writer, stage: String) {
        for (sample in samples) {
            val fields = listOf(utc, startMs, endMs, endMs - startMs, command, sample.source,
                sample.signal, sample.value, sample.unit, sample.quality, raw, stage)
            writer.write(fields.joinToString(",", postfix = "\r\n") {
                "\"" + it.toString().replace("\"", "\"\"") + "\""
            })
        }
        writer.flush()
    }

    companion object {
        const val HEADER = "response_utc,request_elapsed_ms,response_elapsed_ms,latency_ms,command,source,signal,value,unit,quality,raw_reply,stage\r\n"
    }
}

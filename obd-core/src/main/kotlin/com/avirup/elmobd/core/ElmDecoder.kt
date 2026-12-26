package com.avirup.elmobd.core

enum class AdapterError {
    UnknownCommand, NoData, Stopped, UnableToConnect, BusInit, BusBusy, BusError, CanError,
    DataError, BufferFull, LowVoltageReset, Other
}

// One reply without echo and progress text. A damaged reply keeps its lines beside the error.
data class ElmReply(val lines: List<String>, val error: AdapterError?, val echoed: Boolean, val searched: Boolean) {
    val ok get() = error == null && lines == listOf("OK")
    // The adapter's start-up text. Unexpected anywhere except after a reset or an identity request.
    val hasBanner get() = lines.any { ElmDecoder.elm.containsMatchIn(it) }
}

// The only code that interprets adapter text. It says what arrived, not what to do about it.
object ElmDecoder {
    internal val elm = Regex("ELM3\\d\\d(?:\\s*v?\\s*([0-9]+\\.[0-9]+[a-z]?))?", RegexOption.IGNORE_CASE)
    private val searching = Regex("^SEARCHING\\.*\\s*", RegexOption.IGNORE_CASE)
    private val busInit = Regex("^BUS INIT:?\\s*\\.*\\s*", RegexOption.IGNORE_CASE)
    private val exact = mapOf(
        "?" to AdapterError.UnknownCommand, "NO DATA" to AdapterError.NoData, "STOPPED" to AdapterError.Stopped,
        "UNABLE TO CONNECT" to AdapterError.UnableToConnect, "BUS BUSY" to AdapterError.BusBusy,
        "BUS ERROR" to AdapterError.BusError, "FB ERROR" to AdapterError.BusError, "CAN ERROR" to AdapterError.CanError,
        "BUFFER FULL" to AdapterError.BufferFull, "LV RESET" to AdapterError.LowVoltageReset,
        "ERROR" to AdapterError.Other, "ACT ALERT" to AdapterError.Other
    )

    fun decode(wire: String, raw: String): ElmReply {
        // The ELM327 data sheet asks receivers to ignore zero bytes.
        var lines = raw.replace("\u0000", "").split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val echoed = lines.firstOrNull()?.squeezed() == wire
        if (echoed) lines = lines.drop(1)

        var searched = false
        var error: AdapterError? = null
        lines = lines.mapNotNull { line ->
            var rest = line
            if (searching.containsMatchIn(rest)) {
                searched = true
                rest = rest.replace(searching, "")
            }
            if (busInit.containsMatchIn(rest)) {
                searched = true
                rest = rest.replace(busInit, "")
                if (rest.equals("OK", true)) rest = ""
                if (rest.equals("ERROR", true)) { error = AdapterError.BusInit; return@mapNotNull line }
            }
            rest.takeIf { it.isNotEmpty() }
        }
        if (error == null) error = lines.firstNotNullOfOrNull(::errorIn)
        return ElmReply(lines, error, echoed, searched)
    }

    private fun errorIn(line: String): AdapterError? {
        val text = line.uppercase()
        return exact[text] ?: when {
            text.endsWith("DATA ERROR") || text.endsWith("RX ERROR") -> AdapterError.DataError
            Regex("ERR\\d\\d").matches(text) -> AdapterError.Other
            else -> null
        }
    }

    fun text(reply: ElmReply): String? =
        if (reply.error != null || reply.ok) null else reply.lines.joinToString(" ").ifEmpty { null }

    fun firmware(reply: ElmReply): Firmware? {
        val banner = reply.lines.firstNotNullOfOrNull { elm.find(it) }
        if (banner != null) return Firmware(banner.value.trim(), banner.groupValues[1].ifEmpty { null })
        return text(reply)?.let { Firmware(it, null) }
    }

    // "A6" means that protocol 6 was found automatically. Null before any protocol is known.
    fun protocolCode(reply: ElmReply): Char? =
        Regex("A?([1-9A-C])").matchEntire(reply.lines.singleOrNull()?.squeezed().orEmpty())?.groupValues?.get(1)?.single()

    fun voltage(reply: ElmReply): Double? =
        Regex("([0-9]{1,2}(?:\\.[0-9]+)?)V?").matchEntire(reply.lines.singleOrNull()?.squeezed().orEmpty())
            ?.groupValues?.get(1)?.toDouble()

    private fun String.squeezed() = filterNot(Char::isWhitespace).uppercase()
}

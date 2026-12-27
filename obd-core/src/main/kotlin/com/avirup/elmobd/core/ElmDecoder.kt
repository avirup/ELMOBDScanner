package com.avirup.elmobd.core

enum class AdapterError {
    UnknownCommand, NoData, Stopped, UnableToConnect, BusInit, BusBusy, BusError, CanError,
    DataError, BufferFull, LowVoltageReset, Other
}

// One reply without echo and progress text. A damaged reply keeps its lines beside the error.
// "restarted" means that the adapter lost its settings. It is also true after a requested reset.
data class ElmReply(val lines: List<String>, val error: AdapterError?, val echoed: Boolean, val searched: Boolean,
                    val restarted: Boolean, val hasBanner: Boolean, val canBlocked: Boolean = false) {
    val ok get() = error == null && lines == listOf("OK")
}

// The only code that interprets adapter text. It says what arrived, not what to do about it.
object ElmDecoder {
    private val elm = Regex("ELM3\\d\\d(?:\\s*v?\\s*([0-9]+\\.[0-9]+[a-z]?))?", RegexOption.IGNORE_CASE)
    private val searching = Regex("^SEARCHING\\.*\\s*", RegexOption.IGNORE_CASE)
    private val busInit = Regex("^BUS INIT:?\\s*\\.*\\s*", RegexOption.IGNORE_CASE)
    private val exact = mapOf(
        "?" to AdapterError.UnknownCommand, "NO DATA" to AdapterError.NoData, "STOPPED" to AdapterError.Stopped,
        "UNABLE TO CONNECT" to AdapterError.UnableToConnect, "BUS BUSY" to AdapterError.BusBusy,
        "BUS ERROR" to AdapterError.BusError, "FB ERROR" to AdapterError.BusError, "CAN ERROR" to AdapterError.CanError,
        "BUFFER FULL" to AdapterError.BufferFull, "LV RESET" to AdapterError.LowVoltageReset,
        "ERROR" to AdapterError.Other
    )
    // Both follow a full restart, but neither prints the start-up text.
    private val faults = setOf("LV RESET", "ERR94")
    // ACT comes a minute before sleep and any command stops it. LP comes two seconds before and nothing stops it.
    private val alert = Regex("!?(ACT|LP) ALERT", RegexOption.IGNORE_CASE)
    private val sleep = Regex("!?LP ALERT", RegexOption.IGNORE_CASE)
    private val internalError = Regex("ERR\\d\\d")
    private val carData = Regex("[0-9A-F:\\s]+", RegexOption.IGNORE_CASE)
    private val protocolReply = Regex("A?([1-9A-C])")
    private val voltageReply = Regex("([0-9]{1,2}(?:\\.[0-9]+)?)V?")

    // The ELM327 data sheet asks receivers to ignore zero bytes.
    private fun split(raw: String) =
        raw.replace("\u0000", "").split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    // Warnings arrive at any time, also without a prompt, so both of these accept unfinished text.
    fun fallsAsleep(raw: String) = split(raw).any(sleep::matches)
    fun saysNothing(raw: String) = split(raw).all(alert::matches)

    // The link may close before anyone asks for the next command. Validate candidates with the
    // normal decoder so progress text counts and a fault name inside a description does not.
    fun reportsCanFault(raw: String): Boolean {
        val clean = raw.replace("\u0000", "")
        return faults.any { clean.contains(it, ignoreCase = true) } && decode("", clean).canBlocked
    }

    fun decode(wire: String, raw: String): ElmReply {
        // Removed first, because a warning can come before the echo.
        var lines = split(raw).filterNot(alert::matches)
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
        // AT@1 can name the chip. A separate start-up line still counts.
        val hasBanner = if (wire == "AT@1") lines.drop(1).any(elm::matches)
                        else lines.any(elm::containsMatchIn)
        val canBlocked = lines.any { it.uppercase() in faults }
        val restarted = (hasBanner && wire != "ATI") || canBlocked
        return ElmReply(lines, error, echoed, searched, restarted, hasBanner, canBlocked)
    }

    private fun errorIn(line: String): AdapterError? {
        val text = line.uppercase()
        return exact[text] ?: when {
            text.endsWith("DATA ERROR") || text.endsWith("RX ERROR") -> AdapterError.DataError
            internalError.matches(text) -> AdapterError.Other
            else -> null
        }
    }

    fun text(reply: ElmReply): String? =
        if (reply.error != null || reply.ok) null else reply.lines.joinToString(" ").ifEmpty { null }

    fun firmware(reply: ElmReply): Firmware? {
        if (reply.error != null) return null
        val banner = reply.lines.firstNotNullOfOrNull { elm.find(it) }
        if (banner != null) return Firmware(banner.value.trim(), banner.groupValues[1].ifEmpty { null })
        // A stray reply from the car is not a name.
        if (reply.lines.any(carData::matches)) return null
        return text(reply)?.let { Firmware(it, null) }
    }

    private fun ElmReply.singleValue(pattern: Regex): String? =
        lines.singleOrNull()?.let { pattern.matchEntire(it.squeezed())?.groupValues?.get(1) }

    // "A6" means that protocol 6 was found automatically. Null before any protocol is known.
    fun protocolCode(reply: ElmReply): Char? = reply.singleValue(protocolReply)?.single()

    fun voltage(reply: ElmReply): Double? = reply.singleValue(voltageReply)?.toDouble()

    // Adapter text can contain spaces even inside an echoed command.
    private fun String.squeezed() = filterNot(Char::isWhitespace).uppercase()
}

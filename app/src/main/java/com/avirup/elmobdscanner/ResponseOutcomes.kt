package com.avirup.elmobdscanner

// Stable attempt labels in sessions.db. Support concerns the response layout only.
internal enum class Reply {
    VALID, STATIC, FILLER, UNKNOWN, UNSUPPORTED, TEMPORARY, NEGATIVE,
    NO_DATA, BUSY, UNAVAILABLE, WRONG_RESPONDER, CONFLICT, TRUNCATED,
    MALFORMED, TIMEOUT, DISCONNECTED, INTERRUPTED, SKIPPED
}

internal fun String.isFiller() = isNotEmpty() && (all { it == '0' } || all { it == 'F' })

internal data class ResponseOutcome(val kind: Reply, val source: String? = null,
                                    val service: String? = null, val reason: String? = null) {
    val label get() = listOfNotNull(kind.name,service,reason).joinToString(" ")
}

private val canResponse = Regex("([0-9A-F]{3}|18DAF1[0-9A-F]{2})(?:[0-9A-F]{2})+")
private val negativeResponse = Regex("7F[0-9A-F]{4}")

// Per capture only. Never store payloads here across runs or compare different targets.
internal class ResponseHistory {
    private val last = mutableMapOf<Pair<String,String>,String>()

    fun classify(tx: Transaction, expected: String?): ResponseOutcome {
        val quality = tx.samples.firstOrNull()?.quality
        val cmd = tx.command
        val raw = tx.raw.removeSuffix(">").trim().uppercase()
        val status = when {
            quality == "Interrupted" -> Reply.INTERRUPTED
            quality == "Timeout" -> Reply.TIMEOUT
            quality == "Disconnected" -> Reply.DISCONNECTED
            raw == "NO DATA" -> Reply.NO_DATA
            raw == "BUS BUSY" || raw == "BUSY" -> Reply.BUSY
            raw in setOf("?","STOPPED","UNABLE TO CONNECT","BUFFER FULL") || "ERROR" in raw -> Reply.UNAVAILABLE
            quality in setOf("Conflicting replies","Ambiguous responders") -> Reply.CONFLICT
            else -> null
        }
        if (status != null) return ResponseOutcome(status)
        val sources = tx.samples.map { it.source }.distinct()
        val lines = raw.lines().map { it.filterNot(Char::isWhitespace) }.filter(String::isNotEmpty)
        val ids = lines.mapNotNull { canResponse.matchEntire(it)?.groupValues?.get(1) }
        if (ids.distinct().size > 1 || sources.size > 1)
            return ResponseOutcome(Reply.CONFLICT)
        val source = ids.firstOrNull() ?: sources.singleOrNull()?.takeUnless { it.startsWith("Unknown") }
        fun result(kind: Reply) = ResponseOutcome(kind,source)
        if (expected != null && source != null && source != "Adapter" && source != expected)
            return result(Reply.WRONG_RESPONDER)
        val body = if (ids.isEmpty()) lines.singleOrNull().orEmpty() else canMessage(raw,expected)?.second
        if (body == null) {
            if (ids.size != lines.size) return result(Reply.MALFORMED)
            val pci = lines.first().drop(ids.first().length)
            return result(when {
                lines.size > 1 && pci.startsWith("0") -> Reply.CONFLICT
                pci.startsWith("1") || pci.startsWith("0") && pci.length < 2+2*pci[1].digitToInt(16) -> Reply.TRUNCATED
                else -> Reply.MALFORMED
            })
        }
        if (expected != null && source == null && cmd != "ATRV") return result(Reply.MALFORMED)
        if (negativeResponse.matches(body) && body.substring(2,4) == cmd.take(2)) {
            val reason = body.takeLast(2)
            val kind = when (reason) {
                "11","12","31" -> Reply.UNSUPPORTED
                "21","22","78" -> Reply.TEMPORARY
                else -> Reply.NEGATIVE
            }
            return ResponseOutcome(kind,source,cmd.take(2),reason)
        }
        val manufacturer = cmd.startsWith("21") || cmd.startsWith("22")
        if (manufacturer && (source == null || ids.isEmpty())) return result(Reply.MALFORMED)
        val prefix = if (manufacturer || cmd.startsWith("01") && cmd.length == 4)
            hex(cmd.take(2).toInt(16)+64)+cmd.drop(2) else null
        if (prefix != null && ids.isNotEmpty()) {
            if (!body.startsWith(prefix)) return result(Reply.MALFORMED)
            val data = body.drop(prefix.length)
            val width = when {
                manufacturer && source == "7E8" -> blockSizes[cmd]
                cmd.startsWith("01") && cmd.drop(2).toInt(16) % 32 == 0 -> 4
                else -> measurements[cmd]?.bytes
            }
            if (data.isEmpty() || width != null && data.length < width*2) return result(Reply.TRUNCATED)
            if (width != null && data.length != width*2) return result(Reply.MALFORMED)
            if (manufacturer && data.isFiller()) return result(Reply.FILLER)
            if (width != null && (manufacturer || quality == "valid")) {
                val prior = last.put(source!! to cmd,data)
                return result(if (prior == data) Reply.STATIC else Reply.VALID)
            }
            if (manufacturer || quality == "unscaled") return result(Reply.UNKNOWN)
        }
        return result(when (quality) {
            "valid","unadvertised-valid" -> Reply.VALID
            "experimental","unscaled","legacy-unverified","unadvertised-unscaled" -> Reply.UNKNOWN
            "Blank block" -> Reply.FILLER
            else -> Reply.MALFORMED
        })
    }
}

internal val rejectedReplies = setOf(Reply.WRONG_RESPONDER,Reply.CONFLICT,Reply.TRUNCATED,Reply.MALFORMED,
    Reply.FILLER,Reply.NO_DATA,Reply.UNAVAILABLE,Reply.BUSY)

// Fault scans address every ECU at once. Several ECUs answering is normal when each
// reading names its own source. Comparisons and timing tests still need one ECU.
internal fun List<Reading>.attributed() = isNotEmpty() &&
    all { it.quality in setOf("valid","unscaled") && !it.source.startsWith("Unknown") } &&
    groupBy { it.source to it.signal }.values.all { it.size == 1 }

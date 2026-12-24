package com.avirup.elmobdscanner

// Parked surveys for any car. Each one asks only for what the car says it supports.
internal enum class Survey(val title: String, val detail: String, val needsCan: Boolean) {
    Readings("Standard readings survey", "Reads every advertised standard reading once, including those the app does not show live.", false),
    Emissions("Emissions survey", "Reads readiness, on-board monitor results and in-use counters.", true),
    Identity("Identification survey", "Reads the VIN, calibration, verification number and ECU name.", true);

    val private get() = this == Identity
}

internal class SurveyResult(val text: String, val complete: Boolean)

private const val SURVEY_MS = 600_000L
private const val SURVEY_BATCH = 5

internal fun standardSurvey(survey: Survey, advertised: Set<Int>, protocol: String?, stopped: () -> Boolean, now: () -> Long,
                            status: (String) -> Unit, request: (String) -> Transaction): SurveyResult {
    if (survey.needsCan && protocol !in canProtocols) return SurveyResult("Stopped · this survey needs a CAN connection",false)
    val began = now()
    val details = StringBuilder()
    val answered = mutableListOf<String>()
    val missing = mutableListOf<String>()
    var reason: String? = null
    var source: String? = null
    var remaining = 0
    fun parked() {
        val speed = request("010D").samples.singleOrNull()
        if (speed == null || speed.quality != "valid" || speed.value.toDoubleOrNull() != 0.0 || source != null && speed.source != source)
            reason = "Stopped · speed unavailable, ambiguous or vehicle moving"
        else source = speed.source
        remaining = SURVEY_BATCH
    }
    fun ask(cmd: String): Transaction? {
        if (remaining == 0 && reason == null && !stopped()) parked()
        when {
            reason != null -> return null
            stopped() -> reason = "Stopped by you"
            now() - began >= SURVEY_MS -> reason = "Stopped · time limit of ${SURVEY_MS / 60_000} min reached"
        }
        if (reason != null) return null
        remaining--
        status("${survey.title} · $cmd")
        return request(cmd)
    }
    // Several ECUs can answer. Everything that any of them advertises is asked.
    fun supported(service: String, base: Int): Set<Int> {
        val prefix = hex(service.toInt(16) + 64) + hex(base)
        val raw = ask(service + hex(base))?.raw?.removeSuffix(">") ?: return emptySet()
        return payloads(raw,prefix).map { it.second.drop(4) }.filter { it.length == 8 }.flatMap { bits ->
            val mask = bits.toLong(16)
            (1..32).filter { mask and (1L shl (32 - it)) != 0L }.map { base + it }
        }.toSet()
    }
    fun read(cmd: String) {
        val tx = ask(cmd) ?: return
        val usable = tx.samples.filter { it.value.isNotEmpty() }
        if (usable.isEmpty()) missing += cmd else answered += cmd
        details.appendLine("\n$cmd · ${tx.samples.first().signal}")
        if (usable.isEmpty()) details.appendLine(tx.samples.first().quality)
        else if (survey.private) details.appendLine("Private · saved in the recording")
        else usable.forEach { details.appendLine("${it.source} · ${it.signal} · ${it.value} ${it.unit}".trim()) }
    }
    when (survey) {
        Survey.Readings -> advertised.sorted().filter { it % 32 != 0 && it != 13 }.forEach { read("01" + hex(it)) }
        Survey.Emissions -> {
            listOf(0x01,0x41).filter { it in advertised }.forEach { read("01" + hex(it)) }
            var base = 0
            while (base <= 0xE0) {
                val page = supported("06",base)
                page.filter { it % 32 != 0 }.sorted().forEach { read("06" + hex(it)) }
                if (base + 32 !in page) break
                base += 32
            }
            supported("09",0).filter { it == 0x08 || it == 0x0B }.sorted().forEach { read("09" + hex(it)) }
        }
        Survey.Identity -> supported("09",0).filter { it in setOf(0x02,0x04,0x06,0x0A) }.sorted().forEach { read("09" + hex(it)) }
    }
    val text = buildString {
        appendLine(reason ?: "Survey complete · ${answered.size} of ${answered.size + missing.size} answered")
        appendLine(survey.title)
        if (answered.isEmpty() && missing.isEmpty()) appendLine("The car advertises nothing for this survey.")
        if (missing.isNotEmpty()) appendLine("No usable reply · " + missing.joinToString())
        appendLine("Only advertised items were requested. A missing reply is not a fault.")
        append(details)
    }
    return SurveyResult(text.trimEnd(),reason == null)
}

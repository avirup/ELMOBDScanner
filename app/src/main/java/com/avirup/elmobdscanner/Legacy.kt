package com.avirup.elmobdscanner

// ISO 14230 read services. No session changes or security access.
// Include the remaining local IDs adjacent to Hyundai's known engine blocks,
// plus the related-model engine data identifiers absent from the original catalogue.
internal val olderIdentification = (0x80..0x9B).map { "1A" + hex(it) }
internal val olderFaults = listOf("17FF00","1800FF00","1802FF00","1804FF00","18E0FF00")
internal val otherEngineReads = (0..0x27).map { "21" + hex(it) }.filterNot { it in hyundaiFields } +
    listOf("21A0","2221A0","22E003","22E005","22E006","22E009","22E013","22E020",
        "22E021","22E023","22E0F1","22E0F2","22ED02","22ED03","22ED04","22ED06",
        "22ED07","22ED08","22ED13","22ED1D","22ED29","22ED94")

internal fun olderRecords(cmd: String, data: String, source: String): List<Reading> {
    if (cmd in olderIdentification) {
        val bytes = data.chunked(2).map { it.toInt(16) }.dropLastWhile { it == 0 || it == 255 }
        val text = if (bytes.isNotEmpty() && bytes.all { it in 32..126 })
            bytes.map { it.toChar() }.joinToString("").trim() else ""
        return listOf(Reading("Legacy ECU identification ${cmd.drop(2)}",source,
            text.ifBlank { "Hex $data" },"","experimental"))
    }
    if (cmd in olderFaults && cmd != "18E0FF00") {
        val count = data.take(2).toInt(16)
        if (data.length == 2 + 6*count) {
            val codes = data.drop(2).chunked(6).map { record ->
                Reading("Legacy DTC ${record.take(4)}",source,"Status 0x${record.takeLast(2)}","","experimental")
            }
            return codes.ifEmpty { listOf(Reading("Legacy DTC count",source,"0","","experimental")) }
        }
    }
    return listOf(Reading("Unmapped reply $cmd",source,data,"hex","unscaled"))
}

// Bounded read-only coverage for the calibrated engine ECU.
internal val extendedReads by lazy {
    val known = (otherEngineReads + hyundaiFields.keys +
        moduleFields.keys.filter { it.startsWith("7E0.") }.map { it.substringAfter('.') }).toSet()
    ((0..255).map { "21" + hex(it) } + (0..63).map { "22E0" + hex(it) }).toSet() - known
}

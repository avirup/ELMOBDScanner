package com.avirup.elmobdscanner

// Record layouts fixed by ISO 14230 and ISO 14229, the same on every car. They are used for a
// request whose vehicle file lists no fields. Null means the reply does not have the layout.
internal fun standardRecords(read: String, data: String, source: String): List<Reading>? = when (read.take(2)) {
    "1A" -> {
        val bytes = data.chunked(2).map { it.toInt(16) }.dropLastWhile { it == 0 || it == 255 }
        if (bytes.isEmpty() || bytes.any { it !in 32..126 }) null else listOf(Reading("ECU identification ${read.drop(2)}",source,
            bytes.map { it.toChar() }.joinToString("").trim(),"","experimental"))
    }
    "17","18" -> data.take(2).toIntOrNull(16)?.takeIf { data.length == 2 + 6*it }?.let {
        data.drop(2).chunked(6).map { record ->
            Reading("Fault ${dtc(record.take(4))}",source,"Status 0x${record.takeLast(2)}","","experimental")
        }.ifEmpty { listOf(Reading("Fault count",source,"0","","experimental")) }
    }
    "19" -> udsFaults(read,data,source).takeUnless { rows -> rows.any { it.quality == "Unexpected data length" } }
    else -> null
}

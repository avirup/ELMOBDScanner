package com.avirup.elmobdscanner

internal fun snapshot(before: Boolean, stopped: () -> Boolean, ask: (String) -> String) {
    val adapter = if (before) listOf("ATI", "AT@1", "ATDP", "ATDPN") else emptyList()
    for (command in adapter + listOf("ATIGN", "ATCS", "ATRV", "03", "07", "0A")) {
        if (stopped()) return
        ask(command)
    }
    // Read frame zero and supported monitor IDs. Follow continuation bits only.
    for (mode in if (before) listOf("09", "02", "06") else listOf("02", "06")) {
        val suffix = if (mode == "02") "00" else ""
        for (base in 0..224 step 32) {
            if (stopped()) return
            val query = mode + hex(base) + suffix
            val prefix = hex(mode.toInt(16) + 64) + hex(base) + suffix
            val masks = payloads(ask(query), prefix).mapNotNull {
                it.second.drop(prefix.length).takeIf { bits -> bits.length == 8 }?.toLong(16)
            }
            val mask = masks.fold(0L) { acc, bits -> acc or bits }
            for (index in 1..31) {
                if (stopped()) return
                val id = base + index
                val supported = mask and (1L shl (32 - index)) != 0L
                val wanted = when (mode) {
                    "02" -> if (id == 2) true else supported && id in names
                    "09" -> id in listOf(2,4,6,8,10) && (supported || masks.isEmpty())
                    else -> supported
                }
                if (wanted) ask(mode + hex(id) + suffix)
            }
            if (mask and 1L == 0L) break
        }
    }
}

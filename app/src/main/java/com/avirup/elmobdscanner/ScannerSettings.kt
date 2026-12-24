package com.avirup.elmobdscanner

import java.io.IOException

// Per socket. Only the current lease's worker can modify the settings.
// Track acknowledged commands, including changes made directly by a diagnostic script.
internal class ScannerSettings {
    private val values = mutableMapOf<String, String>()
    private var baseline = emptyMap<String, String>()
    private var applied = Strategy.Standard
    private val keys = listOf("ATFCSM", "ATCRA", "ATSH", "ATST", "ATAT", "ATSP", "ATH", "ATE", "ATL", "ATS")
    private val defaults = mapOf("ATFCSM" to "ATFCSM0", "ATCRA" to "ATAR", "ATST" to "ATST00", "ATAT" to "ATAT1")

    fun observe(command: String, raw: String) {
        if (!command.startsWith("AT")) return
        if (command == "ATZ") {
            values.clear()
            baseline = emptyMap()
            applied = Strategy.Standard
            return
        }
        if (command == "ATDPN") {
            // Only 11-bit CAN has the 7DF functional request header.
            if (raw.trim().uppercase().removePrefix("A") in setOf("6", "8"))
                values.putIfAbsent("ATSH", "ATSH7DF")
            return
        }
        if (raw.lineSequence().none { it.trim().equals("OK", true) }) return
        val key = if (command == "ATAR") "ATCRA" else keys.firstOrNull { command.startsWith(it) } ?: return
        values[key] = command
    }

    fun discovered() {
        baseline = defaults + values
    }

    fun configure(wanted: Strategy, ecu: String, send: (String) -> String) {
        if (wanted == applied) return
        for (command in applied.reset()) verify(command, send)
        applied = Strategy.Standard
        for (command in wanted.setup(ecu)) verify(command, send)
        applied = wanted
    }

    fun restore(send: (String) -> String) {
        configure(Strategy.Standard, "", send)
        // Manual flow-control data/header are dormant once ATFCSM0 is restored.
        for (key in keys) {
            val actual = values[key] ?: continue
            val target = baseline[key] ?: throw IOException("Unknown adapter baseline for $key. Reconnect.")
            if (actual != target) verify(target, send)
        }
    }

    private fun verify(command: String, send: (String) -> String) {
        if (!send(command).trim().equals("OK", true) || command !in values.values)
            throw IOException("Adapter rejected $command. Reconnect.")
    }
}

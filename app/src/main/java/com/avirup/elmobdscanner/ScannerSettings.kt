package com.avirup.elmobdscanner

import java.io.IOException

/**
 * Remembers which settings the adapter has now, and which it should go back to.
 *
 * The adapter has settings of its own, changed with commands that start with AT. For example,
 * "ATST0A" makes it wait only 40 ms for the car. The adapter keeps a setting until it is changed
 * again or reset. If a test changed one and left it, the next trip could lose readings without
 * any obvious reason. This class exists so that can be put right.
 *
 * It works like a hotel room checklist:
 *   - [observe] notes every change as it happens.
 *   - [discovered] records how the room should look, once the car has been identified.
 *   - [restore] compares the two and puts back whatever is different.
 *
 * There is one of these for each connection. It has no lock of its own, because only the part
 * holding the lease sends commands, so only one thread at a time can be changing settings.
 */
internal class ScannerSettings {
    // How the adapter is set now. A map is a list of pairs: look up a name and get its value.
    // Here the name is the kind of setting and the value is the last command that was accepted,
    // for example "ATST" -> "ATST0A".
    private val values = mutableMapOf<String, String>()
    // How it should be set when a trip or test has finished. Same layout as above.
    private var baseline = emptyMap<String, String>()
    // The timing strategy in use. See Strategy in Adaptive.kt.
    private var applied = Strategy.Standard

    // The kinds of setting this class keeps track of:
    //   ATFCSM  how to ask the car for the rest of a long reply
    //   ATCRA   listen to replies from one ECU only
    //   ATSH    which ECU the request is addressed to
    //   ATST    how long to wait for the car
    //   ATAT    let the adapter shorten that wait by itself
    //   ATSP    which protocol the car uses
    //   ATH     show which ECU sent each reply
    //   ATE     repeat each command back
    //   ATL     add an extra line break to each line
    //   ATS     put spaces between the bytes
    // Order matters. ATS must be last, because ATSH, ATST and ATSP also begin with "ATS".
    private val keys = listOf("ATFCSM", "ATCRA", "ATSH", "ATST", "ATAT", "ATSP", "ATH", "ATE", "ATL", "ATS")
    // Normal values for settings that discovery does not touch, so they are never in "values" then.
    // ATAR is the opposite of ATCRA: listen to every ECU that would normally answer.
    private val defaults = mapOf("ATFCSM" to "ATFCSM0", "ATCRA" to "ATAR", "ATST" to "ATST00", "ATAT" to "ATAT1")

    /**
     * Called by Lease.exchange after every reply, whoever sent the command. That way it also sees
     * settings changed directly by a diagnostic test, not only those changed by [configure].
     */
    fun observe(command: String, raw: String) {
        // Commands for the car, such as 010C, do not change the adapter.
        if (!command.startsWith("AT")) return
        // ATZ restarts the adapter, which forgets everything. So must we.
        if (command == "ATZ") {
            values.clear()
            baseline = emptyMap()
            applied = Strategy.Standard
            return
        }
        // ATDPN asks for the protocol number. The adapter picks a suitable address by itself, so no
        // ATSH command was ever sent for us to note. Work it out from the protocol instead. A reply
        // of "A6" means protocol 6, chosen automatically. putIfAbsent keeps any address already noted.
        if (command == "ATDPN") {
            broadcastHeader(raw.trim().uppercase().removePrefix("A"))?.let { values.putIfAbsent("ATSH", it) }
            return
        }
        // Only "OK" means the change was accepted. Otherwise the old setting still applies.
        if (raw.lineSequence().none { it.trim().equals("OK", true) }) return
        // Find which kind of setting this is. Ignore kinds that are not on the list.
        val key = if (command == "ATAR") "ATCRA" else keys.firstOrNull { command.startsWith(it) } ?: return
        values[key] = command
    }

    /**
     * Called when discovery gives the adapter back. The present settings suit this car, so they
     * become the baseline. Adding two maps joins them, and where both have the same name the
     * second one wins. So real values from discovery replace the defaults.
     */
    fun discovered() {
        baseline = defaults + values
    }

    /**
     * Switches to another timing strategy: first undo the old one, then set up the new one.
     *
     * [send] is a function that sends a command and returns the reply. ScannerConnection supplies
     * it, so this class can use the adapter without knowing anything about Bluetooth.
     */
    fun configure(wanted: Strategy, ecu: String, send: (String) -> String) {
        // Live preview calls this before every command. Usually there is nothing to change.
        if (wanted == applied) return
        for (command in applied.reset()) verify(command, send)
        // Recorded half way too, so a failure in the next line does not leave a wrong note behind.
        applied = Strategy.Standard
        for (command in wanted.setup(ecu)) verify(command, send)
        applied = wanted
    }

    /**
     * Puts every setting back to the baseline. Only sends commands for settings that differ, so
     * after an ordinary trip there may be nothing to send at all.
     */
    fun restore(send: (String) -> String) {
        configure(Strategy.Standard, "", send)
        // The line above only undoes a strategy. This also undoes changes made directly by a test.
        // Two related settings, ATFCSH and ATFCSD, are not tracked. The adapter ignores them once
        // ATFCSM is back to 0.
        for (key in keys) {
            // Never set on this connection, so there is nothing to undo. "continue" skips to the next.
            val actual = values[key] ?: continue
            // It was changed, but we never learned its normal value. Guessing could spoil readings.
            val target = baseline[key] ?: throw IOException("Unknown adapter baseline for $key. Reconnect.")
            if (actual != target) verify(target, send)
        }
    }

    /**
     * Sends a settings command and insists that it worked. The reply must be OK, and [observe]
     * must have noted the change. Otherwise the adapter's settings are uncertain, so this fails.
     */
    private fun verify(command: String, send: (String) -> String) {
        if (!send(command).trim().equals("OK", true) || command !in values.values)
            throw IOException("Adapter rejected $command. Reconnect.")
    }
}

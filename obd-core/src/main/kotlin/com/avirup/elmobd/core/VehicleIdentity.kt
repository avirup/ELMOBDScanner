package com.avirup.elmobd.core

// Files can select a retry, never supply a command or an address.
class IdentityRequests(val vin: String = "22F190", val serial: String = "22F18C") {
    init {
        require(vin == "0902" || vin == "22F190") { "Unsupported VIN retry" }
        require(serial == "22F18C") { "Unsupported serial retry" }
    }

    fun retryVin(bus: Protocol?, ecu: String?) =
        if (vin == "22F190" && bus != null && ecu != null) ObdCommands.engineVin(bus, ecu) else ObdCommands.vin
}

// What the ECUs say about which car this is. An immutable snapshot, one answer for each ECU. "complete" means
// that the app has stopped asking. An automatic reconnect keeps that, because it is the same car (R19).
class VehicleIdentity private constructor(
    val vehicle: VehicleScope, private val vins: Map<String, Evidence<String>>,
    private val codes: Map<String, Evidence<Set<String>>>, val complete: Boolean,
    private val serials: Map<String, Evidence<String>> = emptyMap()
) {
    constructor(vehicle: VehicleScope) : this(vehicle, emptyMap(), emptyMap(), false)

    fun serial(ecu: String): Evidence<String> = serials[ecu] ?: Evidence.NotAsked

    fun vin(ecu: String): Evidence<String> = vins[ecu] ?: Evidence.NotAsked
    fun calibrations(ecu: String): Evidence<Set<String>> = codes[ecu] ?: Evidence.NotAsked

    // A used part can carry the VIN of another car, so the main ECU decides when they disagree.
    fun carVin(main: String?): String? = carVin(vins, main)

    // Only what this connection said.
    fun freshVin(main: String?): String? = carVin(vins.filterValues { it.origin?.source == Source.Connection }, main)

    private fun carVin(from: Map<String, Evidence<String>>, main: String?): String? {
        val all = buildSet { for (vin in from.values) if (vin is Evidence.Known) add(vin.value) }
        return all.singleOrNull() ?: (from[main] as? Evidence.Known)?.value
    }

    // Only complete answers. An ECU without any is missing here.
    val calibrationsByEcu: Map<String, Set<String>> =
        buildMap { for ((ecu, code) in codes) if (code is Evidence.Known) put(ecu, code.value) }

    // Whether asking could still help on this connection. An ECU that stayed silent beside others does not count.
    fun lacks(command: ReadCommand<*>): Boolean {
        val facts = if (command === ObdCommands.vin) vins else codes
        return facts.isEmpty() || facts.values.any { it.origin?.source != Source.Connection }
    }

    internal fun with(command: ReadCommand<*>, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Long,
                      adapter: Firmware?): VehicleIdentity {
        require(command.isIdentity)
        val item = command.widths.keys.single()
        fun <T : Any> Map<String, Evidence<T>>.plus(id: String, read: (List<Int>) -> T?) = buildMap<String, Evidence<T>> {
            putAll(this@plus)
            for (answer in answers) {
                val origin = Origin(Fact.Discovery(vehicle, answer.ecu, id), Source.Connection, at, adapter)
                val evidence: Evidence<T> = when (answer) {
                    is EcuAnswer.Data -> if (!answer.complete || command.ecu != null && command.ecu != answer.ecu) Evidence.Invalid
                        else answer.value[item]?.let(read)?.let { Evidence.Known(it, origin) } ?: Evidence.Invalid
                    is EcuAnswer.Refused -> Evidence.of(answer, origin, RequestItem(if (command.isUdsIdentity) 0x22 else ObdDecoder.VEHICLE_INFO, item))
                    is EcuAnswer.Waiting -> Evidence.NotAnswered()
                    is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Evidence.Invalid
                }
                put(answer.ecu, evidence.over(this[answer.ecu] ?: Evidence.NotAsked))
            }
        }
        return when {
            command.isUdsIdentity && item == 0xF18C ->
                VehicleIdentity(vehicle, vins, codes, complete, serials.plus("engineSerial", ::serialOf))
            command === ObdCommands.vin || command.isUdsIdentity ->
                VehicleIdentity(vehicle, vins.plus("vin", ::vinOf), codes, complete, serials)
            else -> VehicleIdentity(vehicle, vins, codes.plus("calibration", ::calibrationsOf), complete, serials)
        }
    }

    internal fun completed() = VehicleIdentity(vehicle, vins, codes, complete = true, serials = serials)

    // What a saved car said, wherever this connection has not answered itself.
    internal fun joined(saved: VehicleIdentity) = VehicleIdentity(vehicle, join(vins, saved.vins), join(codes, saved.codes), complete, serials)

    private fun <T> join(now: Map<String, Evidence<T>>, saved: Map<String, Evidence<T>>) = buildMap {
        putAll(saved)
        for ((ecu, value) in now) put(ecu, value.over(saved[ecu] ?: Evidence.NotAsked))
    }

    internal fun knownVins() = known(vins) { it }
    internal fun knownCalibrations() = known(codes) { it }

    // R19 keeps the completed identity check across transport interruptions, including the answers.
    internal fun reopened() = if (complete) this else VehicleIdentity(vehicle,
        known(vins) { it.reopened() }, known(codes) { it.reopened() }, complete, known(serials) { it.reopened() })

    private fun <T> known(facts: Map<String, Evidence<T>>, change: (Evidence<T>) -> Evidence<T>) =
        facts.filterValues { it is Evidence.Known }.mapValues { change(it.value) }

    companion object {
        fun isVin(text: String) = vinPattern.matches(text) && text.toSet().size > 1

        // Facts from storage. The caller has checked them.
        internal fun of(vehicle: VehicleScope, vins: Map<String, Evidence<String>>, codes: Map<String, Evidence<Set<String>>>) =
            VehicleIdentity(vehicle, vins, codes, complete = false)

        private val vinPattern = Regex("[A-HJ-NPR-Z0-9]{17}")

        // The check digit is not used, because many countries do not require it.
        private fun vinOf(bytes: List<Int>): String? = text(bytes)?.uppercase()
            ?.takeIf(::isVin)

        // Treat unknown binary formats, VIN echoes and common factory defaults as missing.
        fun isSerial(value: String): Boolean {
            if (value.length !in 6..64 || value != value.trim() || value.any { it.code !in 32..126 }) return false
            val key = value.filter(Char::isLetterOrDigit).uppercase()
            return key.toSet().size >= 3 && !isVin(key) &&
                key !in setOf("UNKNOWN", "NOTAVAILABLE", "DEFAULT", "NOTPROGRAMMED", "SERIALNUMBER", "UNDEFINED") &&
                !("01234567890123456789".contains(key) || "98765432109876543210".contains(key))
        }

        private fun serialOf(bytes: List<Int>) = text(bytes)?.takeIf(::isSerial)

        private fun calibrationsOf(bytes: List<Int>): Set<String>? {
            val texts = bytes.chunked(ObdCommands.CALIBRATION_BYTES).map { text(it) ?: return null }
            return buildSet { for (text in texts) if (text.isNotEmpty()) add(text) }.takeIf { it.isNotEmpty() }
        }

        // Null when a byte is not readable text. Zeros and spaces only fill the field.
        private fun text(bytes: List<Int>): String? = bytes.dropLastWhile { it == 0 }.dropWhile { it == 0 }
            .takeIf { all -> all.all { it in 0x20..0x7E } }?.joinToString("") { it.toChar().toString() }?.trim()
    }
}

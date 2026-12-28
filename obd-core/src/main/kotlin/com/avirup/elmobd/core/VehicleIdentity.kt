package com.avirup.elmobd.core

// What the ECUs say about which car this is. An immutable snapshot, one answer for each ECU.
class VehicleIdentity private constructor(
    val vehicle: VehicleScope,
    private val vins: Map<String, Evidence<String>>, private val codes: Map<String, Evidence<Set<String>>>
) {
    constructor(vehicle: VehicleScope) : this(vehicle, emptyMap(), emptyMap())

    fun vin(ecu: String): Evidence<String> = vins[ecu] ?: Evidence.NotAsked
    fun calibrations(ecu: String): Evidence<Set<String>> = codes[ecu] ?: Evidence.NotAsked

    // A used part can carry the VIN of another car, so the main ECU decides when they disagree.
    fun carVin(main: String?): String? {
        val all = vins.values.mapNotNullTo(mutableSetOf()) { (it as? Evidence.Known)?.value }
        return all.singleOrNull() ?: main?.let { (vin(it) as? Evidence.Known)?.value }
    }

    // Only complete answers. An ECU without any is missing here.
    val calibrationsByEcu: Map<String, Set<String>> =
        buildMap { for ((ecu, code) in codes) if (code is Evidence.Known) put(ecu, code.value) }

    // Whether asking again could still help.
    fun lacks(command: ReadCommand<*>, ecu: String): Boolean =
        (if (command === ObdCommands.vin) vin(ecu) else calibrations(ecu)).origin == null

    fun with(command: ReadCommand<*>, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Long, adapter: Firmware?): VehicleIdentity {
        require(command.isIdentity)
        val item = command.widths.keys.single()
        fun <T : Any> Map<String, Evidence<T>>.plus(id: String, read: (List<Int>) -> T?) = buildMap {
            putAll(this@plus)
            for (answer in answers) {
                val origin = Origin(Fact.Discovery(vehicle, answer.ecu, id), Source.Connection, at, adapter)
                val evidence = when (answer) {
                    is EcuAnswer.Data -> answer.value[item]?.let(read)?.let { Evidence.Known(it, origin) } ?: Evidence.Invalid
                    is EcuAnswer.Refused, is EcuAnswer.Waiting -> Evidence.of(answer, origin, RequestItem(ObdDecoder.VEHICLE_INFO, item))
                    is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Evidence.Invalid
                }
                put(answer.ecu, evidence.over(this[answer.ecu] ?: Evidence.NotAsked))
            }
        }
        return if (command === ObdCommands.vin) VehicleIdentity(vehicle, vins.plus("vin", ::vinOf), codes)
        else VehicleIdentity(vehicle, vins, codes.plus("calibration", ::calibrationsOf))
    }

    // Adds what an earlier connection to the same car found.
    fun over(older: VehicleIdentity): VehicleIdentity {
        require(vehicle === older.vehicle) { "Identity belongs to another vehicle" }
        return VehicleIdentity(vehicle, merge(vins, older.vins), merge(codes, older.codes))
    }

    private fun <T> merge(newer: Map<String, Evidence<T>>, older: Map<String, Evidence<T>>) = buildMap {
        putAll(older)
        for ((ecu, value) in newer) put(ecu, value.over(older[ecu] ?: Evidence.NotAsked))
    }

    // Whether this connection reached another car than the earlier one did. Only what it said itself may be in
    // here. A VIN settles it. Without one, a changed calibration or first page is reason enough to start afresh.
    fun isOtherCar(before: VehicleIdentity, main: String?, pages: DiscoveryResult, pagesBefore: DiscoveryResult): Boolean {
        val vin = carVin(main)
        val vinBefore = before.carVin(main)
        if (vin != null && vinBefore != null) return vin != vinBefore
        fun <T, R> differs(now: Evidence<T>, old: Evidence<T>, part: (T) -> R) = now is Evidence.Known && old is Evidence.Known &&
            now.origin.source == Source.Connection && part(now.value) != part(old.value)
        return codes.any { (ecu, code) -> differs(code, before.calibrations(ecu)) { it } } ||
            pages.ecus.any { ecu -> differs(pages.page(ecu, 0), pagesBefore.page(ecu, 0)) { it.pids to it.nextPage } }
    }

    fun reopened() = VehicleIdentity(vehicle, saved(vins), saved(codes))

    private fun <T> saved(facts: Map<String, Evidence<T>>) =
        facts.filterValues { it is Evidence.Known }.mapValues { it.value.reopened() }

    companion object {
        private val vinPattern = Regex("[A-HJ-NPR-Z0-9]{17}")

        // The check digit is not used, because many countries do not require it.
        private fun vinOf(bytes: List<Int>): String? = text(bytes)?.uppercase()
            ?.takeIf { vinPattern.matches(it) && it.toSet().size > 1 }

        private fun calibrationsOf(bytes: List<Int>): Set<String>? {
            val texts = bytes.chunked(ObdCommands.CALIBRATION_BYTES).map { text(it) ?: return null }
            return buildSet { for (text in texts) if (text.isNotEmpty()) add(text) }.takeIf { it.isNotEmpty() }
        }

        // Null when a byte is not readable text. Zeros and spaces only fill the field.
        private fun text(bytes: List<Int>): String? = bytes.dropLastWhile { it == 0 }.dropWhile { it == 0 }
            .takeIf { all -> all.all { it in 0x20..0x7E } }?.joinToString("") { it.toChar().toString() }?.trim()
    }
}

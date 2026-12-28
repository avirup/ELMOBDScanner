package com.avirup.elmobd.core

// What the ECUs say about which car this is. An immutable snapshot, one answer for each ECU. "complete" means
// that the app has stopped asking on this connection.
class VehicleIdentity private constructor(
    val vehicle: VehicleScope, private val vins: Map<String, Evidence<String>>,
    private val codes: Map<String, Evidence<Set<String>>>, val complete: Boolean
) {
    constructor(vehicle: VehicleScope) : this(vehicle, emptyMap(), emptyMap(), false)

    fun vin(ecu: String): Evidence<String> = vins[ecu] ?: Evidence.NotAsked
    fun calibrations(ecu: String): Evidence<Set<String>> = codes[ecu] ?: Evidence.NotAsked

    // A used part can carry the VIN of another car, so the main ECU decides when they disagree.
    fun carVin(main: String?): String? = carVin(vins, main)

    // Only what this connection said.
    fun freshVin(main: String?): String? = carVin(fresh(vins), main)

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
                      adapter: Firmware?, scope: AdapterScope? = null): VehicleIdentity {
        require(command.isIdentity)
        val item = command.widths.keys.single()
        fun <T : Any> Map<String, Evidence<T>>.plus(id: String, read: (List<Int>) -> T?) = buildMap<String, Evidence<T>> {
            putAll(this@plus)
            for (answer in answers) {
                val origin = Origin(Fact.Discovery(vehicle, answer.ecu, id), Source.Connection, at, adapter, scope)
                val evidence: Evidence<T> = when (answer) {
                    is EcuAnswer.Data -> answer.value[item]?.let(read)?.let { Evidence.Known(it, origin) } ?: Evidence.Invalid
                    is EcuAnswer.Refused -> Evidence.of(answer, origin, RequestItem(ObdDecoder.VEHICLE_INFO, item))
                    is EcuAnswer.Waiting -> Evidence.NotAnswered()
                    is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Evidence.Invalid
                }
                put(answer.ecu, evidence.over(this[answer.ecu] ?: Evidence.NotAsked))
            }
        }
        return if (command === ObdCommands.vin) VehicleIdentity(vehicle, vins.plus("vin", ::vinOf), codes, complete)
        else VehicleIdentity(vehicle, vins, codes.plus("calibration", ::calibrationsOf), complete)
    }

    internal fun completed() = VehicleIdentity(vehicle, vins, codes, complete = true)

    // What a saved car said, wherever this connection has not answered itself.
    internal fun joined(saved: VehicleIdentity) = VehicleIdentity(vehicle, join(vins, saved.vins), join(codes, saved.codes), complete)

    private fun <T> join(now: Map<String, Evidence<T>>, saved: Map<String, Evidence<T>>) = buildMap {
        putAll(saved)
        for ((ecu, value) in now) put(ecu, value.over(saved[ecu] ?: Evidence.NotAsked))
    }

    internal fun knownVins() = known(vins) { it }
    internal fun knownCalibrations() = known(codes) { it }

    internal fun reopened() = VehicleIdentity(vehicle, known(vins) { it.reopened() }, known(codes) { it.reopened() }, false)

    // Only what this connection said, for a car that turned out to be another one.
    internal fun movedTo(other: VehicleScope) =
        VehicleIdentity(other, fresh(vins).mapValues { it.value.movedTo(other) },
            fresh(codes).mapValues { it.value.movedTo(other) }, complete)

    // Whether this connection reached another car than "before". A VIN settles it. Without one, a changed
    // calibration or first page is reason enough to start afresh.
    internal fun isOtherCar(before: VehicleIdentity, main: String?, pages: DiscoveryResult, pagesBefore: DiscoveryResult): Boolean {
        val now = fresh(vins)
        fun same(ecu: String?): Boolean? {
            val vin = (now[ecu] as? Evidence.Known)?.value ?: return null
            return (before.vins[ecu] as? Evidence.Known)?.let { it.value == vin }
        }
        same(main)?.let { return !it }
        if (now.keys.any { same(it) == true }) return false
        val vin = carVin(now, main)
        val old = before.carVin(main)
        if (vin != null && old != null) return vin != old
        // A changed first page can arrive before the VIN that explains it.
        if (!complete) return false
        fun <T, R> differs(now: Evidence<T>, old: Evidence<T>, part: (T) -> R) = now is Evidence.Known && old is Evidence.Known &&
            now.origin.source == Source.Connection && part(now.value) != part(old.value)
        return codes.any { (ecu, code) -> differs(code, before.calibrations(ecu)) { it } } ||
            pages.ecus.any { ecu -> differs(pages.page(ecu, 0), pagesBefore.page(ecu, 0)) { it.pids to it.nextPage } }
    }

    private fun <T> known(facts: Map<String, Evidence<T>>, change: (Evidence<T>) -> Evidence<T>) =
        facts.filterValues { it is Evidence.Known }.mapValues { change(it.value) }

    private fun <T> fresh(facts: Map<String, Evidence<T>>) = facts.filterValues { it.origin?.source == Source.Connection }

    companion object {
        fun isVin(text: String) = vinPattern.matches(text) && text.toSet().size > 1

        // Facts from storage. The caller has checked them.
        internal fun of(vehicle: VehicleScope, vins: Map<String, Evidence<String>>, codes: Map<String, Evidence<Set<String>>>) =
            VehicleIdentity(vehicle, vins, codes, complete = false)

        private val vinPattern = Regex("[A-HJ-NPR-Z0-9]{17}")

        // The check digit is not used, because many countries do not require it.
        private fun vinOf(bytes: List<Int>): String? = text(bytes)?.uppercase()
            ?.takeIf(::isVin)

        private fun calibrationsOf(bytes: List<Int>): Set<String>? {
            val texts = bytes.chunked(ObdCommands.CALIBRATION_BYTES).map { text(it) ?: return null }
            return buildSet { for (text in texts) if (text.isNotEmpty()) add(text) }.takeIf { it.isNotEmpty() }
        }

        // Null when a byte is not readable text. Zeros and spaces only fill the field.
        private fun text(bytes: List<Int>): String? = bytes.dropLastWhile { it == 0 }.dropWhile { it == 0 }
            .takeIf { all -> all.all { it in 0x20..0x7E } }?.joinToString("") { it.toChar().toString() }?.trim()
    }
}

package com.avirup.elmobd.core

// A decoded reply may come from outside the addresses a vehicle file may target.
private val can11 = Regex("[0-7][0-9A-F]{2}")
private val can29 = Regex("[01][0-9A-F]{7}")
private val serial = Regex("[0-9A-F]{2}")
private fun Protocol.acceptsSource(ecu: String) = when (framing) {
    Framing.Can11 -> can11
    Framing.Can29 -> can29
    else -> serial
}.matches(ecu)

// One known value with where and when it was seen.
data class Seen<out T>(val value: T, val at: Long, val firmware: Firmware? = null, val adapter: AdapterScope? = null)

// "pages" holds the bytes of each support page.
data class SavedEcu(val vin: Seen<String>? = null, val calibrations: Seen<Set<String>>? = null, val pages: Map<Int, Seen<List<Int>>> = emptyMap())

// What one car has said, as plain data for storage. Only known facts are here, never a failure or a live value.
data class SavedFacts(val protocol: Seen<Protocol>? = null, val ecus: Map<String, SavedEcu> = emptyMap()) {
    init {
        for ((ecu, saved) in ecus) {
            require(protocol != null && protocol.value.acceptsSource(ecu)) { "$ecu is not an ECU address" }
            require(saved.vin == null || VehicleIdentity.isVin(saved.vin.value)) { "$ecu has an invalid VIN" }
            saved.calibrations?.value?.let { codes ->
                require(codes.isNotEmpty() && codes.all { it.isNotBlank() && it.length <= ObdCommands.CALIBRATION_BYTES }) { "$ecu has an invalid calibration" }
            }
            require(saved.pages.isEmpty() || 0 in saved.pages) { "$ecu has no first support page" }
            for ((page, bytes) in saved.pages) SupportBitmap(page, bytes.value)
        }
    }

    // As facts about the car of this scope, known from an earlier connection.
    fun restored(vehicle: VehicleScope): DiscoveryResult {
        fun <T, R> Seen<T>.known(ecu: String?, id: String, change: (T) -> R): Evidence<R> =
            Evidence.Known(change(value), Origin(Fact.Discovery(vehicle, ecu, id), Source.LocalCopy, at, firmware, adapter))
        val vins = mutableMapOf<String, Evidence<String>>()
        val codes = mutableMapOf<String, Evidence<Set<String>>>()
        val pages = mutableMapOf<String, Map<Int, Evidence<SupportBitmap>>>()
        for ((ecu, saved) in ecus) {
            saved.vin?.let { vins[ecu] = it.known(ecu, "vin") { vin -> vin } }
            saved.calibrations?.let { codes[ecu] = it.known(ecu, "calibration") { all -> all } }
            if (saved.pages.isNotEmpty()) pages[ecu] = saved.pages.toSortedMap().mapValues { (page, bytes) ->
                bytes.known(ecu, "support.%02X".format(page)) { SupportBitmap(page, it) }
            }
        }
        return DiscoveryResult.of(vehicle, protocol?.known(null, "protocol") { it } ?: Evidence.NotAsked, pages,
            VehicleIdentity.of(vehicle, vins, codes))
    }

    // Same bus, software and first pages on every ECU. Two cars of one model without a VIN look the same.
    fun looksLike(other: SavedFacts): Boolean {
        fun SavedFacts.marks() = ecus.mapValues { (_, ecu) -> ecu.calibrations?.value to ecu.pages[0]?.value }
        return protocol != null && protocol.value == other.protocol?.value && marks() == other.marks() &&
            ecus.values.any { it.calibrations != null } && ecus.values.any { 0 in it.pages }
    }
}

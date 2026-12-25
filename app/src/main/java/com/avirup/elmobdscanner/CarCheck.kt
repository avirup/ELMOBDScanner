package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.*
import org.json.JSONObject

// What a local profile remembers about the real car. The VIN is kept only in its scrambled form.
internal data class CarIdentity(val vehicleId: String?, val protocol: String, val ecu: String,
                                val calibration: String?, val pages: Map<Int,Long>) {
    fun encode(): String = JSONObject().put("vehicle",vehicleId).put("protocol",protocol).put("ecu",ecu)
        .put("calibration",calibration).put("pages",pages.entries.joinToString(",") { "${it.key}:${it.value}" }).toString()

    // A part that is missing now keeps its remembered value.
    fun update(now: CarIdentity) = now.copy(vehicleId = now.vehicleId ?: vehicleId,calibration = now.calibration ?: calibration,
        pages = if (now.protocol == protocol && now.ecu == ecu) pages + now.pages else now.pages)

    // Everything except the VIN. An unread part never counts as equal or as different.
    fun likeness(now: CarIdentity) = when {
        protocol != now.protocol || ecu != now.ecu -> Likeness.Different
        pages.any { (base,bits) -> now.pages[base].let { it != null && it != bits } } -> Likeness.Different
        calibration != null && now.calibration != null && calibration != now.calibration -> Likeness.Different
        calibration != null && now.calibration == null || !now.pages.keys.containsAll(pages.keys) -> Likeness.Missing
        calibration != now.calibration || pages.keys != now.pages.keys -> Likeness.More
        else -> Likeness.Same
    }

    companion object {
        fun parse(text: String?): CarIdentity? = text?.let {
            runCatching {
                val o = JSONObject(it)
                CarIdentity(o.optString("vehicle").ifEmpty { null },o.getString("protocol"),o.getString("ecu"),
                    o.optString("calibration").ifEmpty { null },o.getString("pages").split(',').filter { p -> p.isNotEmpty() }
                        .associate { p -> p.substringBefore(':').toInt() to p.substringAfter(':').toLong() })
            }.getOrNull()
        }
    }
}

// Missing: something remembered was not read this time. More: something new was reported.
internal enum class Likeness { Same, Missing, More, Different }

// Null when one ECU could not be identified.
internal val VehicleMatch.carIdentity get() = known?.let {
    CarIdentity(it.vehicleId,it.bus,it.ecu,it.calibration,pages.associate { p -> p.base to p.bits })
}

// The vehicle that the connected car looks like. One of the two is set.
internal class Suggestion(val garage: Garage?, val entry: CatalogueEntry?) {
    val name get() = garage?.label ?: entry!!.short
}

internal sealed interface CarCheck {
    // Nothing is connected, or no vehicle is chosen.
    data object Idle : CarCheck
    // The replies were incomplete or had no single source. This is not a mismatch.
    data object Unknown : CarCheck
    // "changed" means the same VIN now reports other software.
    data class Match(val changed: Boolean) : CarCheck
    // Nothing contradicts the choice, but the app cannot confirm it alone.
    data object Ask : CarCheck
    // "sure" means the VIN proves it.
    data class Different(val sure: Boolean, val instead: Suggestion?) : CarCheck
}

// Compares only what pairing already read. "others" are the remaining local profiles.
internal fun compareCar(file: String, own: CarIdentity?, now: CarIdentity?, others: List<Garage>,
                        entries: List<CatalogueEntry>): CarCheck {
    if (now == null) return CarCheck.Unknown
    val facts = VehicleFacts(now.protocol,now.ecu,now.calibration)
    val exact = entries.filter { matchLevel(it.matches,facts) == MatchLevel.Exact }
    val vin = now.vehicleId
    val same = if (vin == null) null else others.find { it.identity?.vehicleId == vin }
    fun instead(): Suggestion? {
        val known = same ?: others.takeIf { vin == null }.orEmpty().singleOrNull { g ->
            g.identity?.let { it.vehicleId == null && it.likeness(now) == Likeness.Same } == true
        }
        return if (known != null) Suggestion(known,null) else exact.singleOrNull()?.let { Suggestion(null,it) }
    }
    if (vin != null) {
        if (own?.vehicleId == vin)
            return CarCheck.Match(own.calibration != null && now.calibration != null && own.calibration != now.calibration)
        if (same != null || own?.vehicleId != null) return CarCheck.Different(true,instead())
    }
    if (own != null) return when (own.likeness(now)) {
        Likeness.Different -> CarCheck.Different(false,instead())
        Likeness.Missing -> CarCheck.Unknown
        Likeness.More -> CarCheck.Ask
        // The VIN was read in only one of the two connections.
        Likeness.Same -> if (own.vehicleId != null) CarCheck.Unknown else if (vin != null) CarCheck.Ask else CarCheck.Match(false)
    }
    return when {
        exact.any { it.id == file } -> CarCheck.Match(false)
        exact.isNotEmpty() -> CarCheck.Different(false,instead())
        else -> CarCheck.Ask
    }
}

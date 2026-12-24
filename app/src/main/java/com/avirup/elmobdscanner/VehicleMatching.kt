package com.avirup.elmobdscanner

import java.security.MessageDigest

// Key changes with the actual adapter, firmware, vehicle, ECU, bus or support map.
// A calibration can identify thousands of cars. Only a verified VIN enables automatic reuse.
internal data class Pairing @JvmOverloads constructor(
    val ecu: String, val key: String?, val vehicleId: String? = null,
    val adapterId: String? = null, val bus: String = "", val calibration: String? = null,
    val firmware: String = ""
) {
    val definitions get() = Definitions.resolve(bus,ecu,calibration)
    companion object {
        fun identify(address: String, firmware: String, protocol: String, maps: Map<String,String>,
                     ask: (String)->String): Pairing? {
            val bus = protocol.trim().uppercase().removePrefix("A")
            if (bus !in listOf("6","7","8","9") || "0100" !in maps) return null
            val payloads = maps.map { (cmd,raw) ->
                val (id,body) = labMessage(raw) ?: return null
                if (body.length != 12 || !body.startsWith("41"+cmd.drop(2))) return null
                id to body
            }
            val ecu = payloads.map { it.first }.distinct().singleOrNull() ?: return null
            if ((ecu.length == 3) != (bus in listOf("6","8"))) return null
            // Header and support-map checks are sufficient for conservative grouping.
            if (address.isBlank()) return Pairing(ecu,null,bus=bus)
            val vin = labMessage(ask("0902"))?.takeIf { it.first == ecu && it.second.startsWith("490201") }
                ?.second?.drop(6)?.chunked(2)?.map { it.toInt(16).toChar() }?.joinToString("")
            val cal = labMessage(ask("0904"))?.takeIf { it.first == ecu && it.second.startsWith("4904") }?.second
            val label = cal?.takeIf { it.startsWith("490401") }?.drop(6)?.chunked(2)?.map { it.toInt(16).toChar() }
                ?.joinToString("")?.trim { it == ' ' || it == '\u0000' }?.takeIf { it.isNotEmpty() && it.all { c -> c in ' '..'~' } }
            fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
                .joinToString("") { hex(it.toInt() and 255) }
            val vehicle = vin?.takeIf { it.matches(Regex("[A-HJ-NPR-Z0-9]{17}")) && it.toSet().size >= 3 }
                ?.let { digest("vehicle|$it") }
            val adapter = address.takeIf { it.isNotBlank() }?.let { digest("adapter|$it") }
            val id = listOf(address,firmware.trim(),bus,payloads,vin,cal).joinToString("|")
            val key = if (vehicle != null && adapter != null && firmware.isNotBlank()) "poll-v1-"+digest(id) else null
            return Pairing(ecu,key,vehicle,adapter,bus,label,firmware.trim())
        }
    }
}

// A positive match authorizes only the templates already reviewed for this target.
// Imported definitions use the same scope check but remain passive decoders.
internal data class VehicleTarget(val bus: String, val ecu: String, val calibration: String,
                                 val vehicle: String? = null) {
    fun exclusion(pair: Pairing?): String? = when {
        pair == null -> "No unambiguous CAN target"
        pair.bus != bus -> "Different protocol"
        pair.ecu != ecu -> "Different ECU address"
        pair.calibration == null -> "Calibration unavailable"
        pair.calibration != calibration -> "Different calibration"
        vehicle != null && pair.vehicleId == null -> "Vehicle identity unavailable"
        vehicle != null && vehicle != pair.vehicleId -> "Different vehicle"
        else -> null
    }
}

internal val eonTarget = VehicleTarget("6","7E8",Definitions.EON_CAL)

internal data class SupportPage(val responder: String?, val base: Int, val bits: Long) {
    val pids = (1..31).filter { bits and (1L shl (32-it)) != 0L }.map { base+it }
}

// Equality of these details can invalidate a previous confirmation. It never proves identity.
internal data class ConfirmationScope(val adapterId: String, val firmware: String, val protocol: String,
    val responder: String, val calibration: String?, val pages: List<SupportPage>)

internal sealed interface VehicleIdentity {
    data class Vin(val vehicleId: String) : VehicleIdentity
    data class Provisional(val scope: ConfirmationScope?) : VehicleIdentity
}

internal data class ResearchCandidate(val command: String, val responder: String?,
                                      val reason: String, val references: List<String> = emptyList())

internal class VehicleMatch(val summary: String, val protocol: String, val pages: List<SupportPage>,
                            val pair: Pairing?, val advertised: Set<Int>) {
    val commands = advertised.map { "01"+hex(it) }.toSet()
    val identity = pair?.vehicleId?.let { VehicleIdentity.Vin(it) } ?: VehicleIdentity.Provisional(
        if (pair?.adapterId != null && pair.firmware.isNotBlank())
            ConfirmationScope(pair.adapterId,pair.firmware,protocol,pair.ecu,pair.calibration,pages)
        else null
    )
    private val responders = pages.mapNotNull { it.responder }.distinct()
    val exclusion = when {
        responders.size > 1 -> "Multiple responders · manufacturer target ambiguous"
        pages.isEmpty() -> "No support map"
        pages.any { it.responder == null } -> "Responder unavailable"
        protocol !in setOf("6","7","8","9") -> "Unsupported or unknown CAN protocol"
        pair == null -> "Incomplete or conflicting support maps"
        else -> eonTarget.exclusion(pair)
    }
    val standard = pages.flatMap { page ->
        page.pids.filter { it in names }.map {
            ResearchCandidate("01"+hex(it),page.responder,"Advertised standard reference")
        }
    }.distinct().sortedWith(compareBy({ it.command },{ it.responder }))
    // Only the comparison runner's bounded allowlist. Never turn package strings into commands.
    val manufacturer = if (exclusion != null) emptyList() else {
        val plan = ResearchPlan(activeBlocks,emptyList())
        val available = standard.filter { it.responder == pair?.ecu }.map { it.command }
        activeBlocks.sorted().map {
            ResearchCandidate(it,pair?.ecu,"Exact protocol, ECU and calibration",plan.refs(it,available))
        }
    }

    fun describe(ranking: List<RankedBlock>) = buildString {
        appendLine(when (identity) {
            is VehicleIdentity.Vin -> "Vehicle identified by VIN"
            is VehicleIdentity.Provisional -> "Provisional vehicle · connection only"
        })
        for ((source,entries) in standard.groupBy { it.responder }) {
            appendLine("Advertised references · ${source ?: "unknown source"} · " +
                entries.joinToString { it.command })
        }
        if (exclusion != null) appendLine("Eon comparison excluded · $exclusion")
        else {
            appendLine("Eon comparison · ${manufacturer.first().reason}")
            for ((entry,_,why) in ranking) appendLine(entry.command + " · " +
                entry.references.joinToString().ifEmpty { "No advertised reference" } + " · " + why)
        }
    }
}

// The caller retains the discovery lease. Identity exchanges bypass the visible transcript.
internal fun matchVehicle(address: String, exchange: (String,Boolean) -> String): VehicleMatch {
    val advertised = linkedSetOf<Int>()
    val pages = mutableListOf<SupportPage>()
    val maps = linkedMapOf<String,String>()
    var firmware = ""
    var protocol = ""
    val summary = discover(advertised,pages::add) { cmd ->
        val raw = exchange(cmd,false)
        when (cmd) {
            "ATI" -> firmware = raw
            "ATDPN" -> protocol = raw
            else -> if (cmd.startsWith("01")) maps[cmd] = raw
        }
        raw
    }
    // A headerless fallback can still supply standard references. It cannot establish identity.
    val single = pages.map { it.responder }.distinct().singleOrNull()
    val pair = if (single == null) null else
        Pairing.identify(address,firmware,protocol,maps) { exchange(it,true) }
    return VehicleMatch(summary,protocol.trim().uppercase().removePrefix("A"),pages.toList(),pair,advertised.toSet())
}

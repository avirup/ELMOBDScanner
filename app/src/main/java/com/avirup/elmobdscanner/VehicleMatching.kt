package com.avirup.elmobdscanner

import java.security.MessageDigest

// Key changes with the actual adapter, firmware, vehicle, ECU, bus or support map.
// A calibration can identify thousands of cars. Only a verified VIN enables automatic reuse.
internal data class Pairing @JvmOverloads constructor(
    val ecu: String, val key: String?, val vehicleId: String? = null,
    val adapterId: String? = null, val bus: String = "", val calibration: String? = null,
    val firmware: String = ""
) {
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
            val calReply = ask("0904")
            val cal = labMessage(calReply)?.takeIf { it.first == ecu && it.second.startsWith("4904") }?.second
            val label = calibrationOf(bus,calReply,ecu)
            val vehicle = vehicleDigest(vin)
            val adapter = address.takeIf { it.isNotBlank() }?.let { digest("adapter|$it") }
            val id = listOf(address,firmware.trim(),bus,payloads,vin,cal).joinToString("|")
            val key = if (vehicle != null && adapter != null && firmware.isNotBlank()) "poll-v1-"+digest(id) else null
            return Pairing(ecu,key,vehicle,adapter,bus,label,firmware.trim())
        }

        // Older protocols. No key, so saved polling settings and grouping stay off as before.
        fun identifySerial(address: String, firmware: String, protocol: String, ecu: String,
                           ask: (String)->String): Pairing? {
            if (address.isBlank()) return null
            // J1850 replies cannot be verified here, so nothing more is asked.
            val readable = protocol in setOf("3","4","5")
            val vin = if (readable) serialMessages(protocol,ask("0902"))?.takeIf { all -> all.all { it.first == ecu } }
                ?.let { all -> joinNumbered(all.map { it.second },"4902") }
                ?.chunked(2)?.map { it.toInt(16).toChar() }?.joinToString("")?.trimStart('\u0000') else null
            return Pairing(ecu,null,vehicleDigest(vin),digest("adapter|$address"),protocol,
                if (readable) calibrationOf(protocol,ask("0904"),ecu) else null,firmware.trim())
        }

        private fun vehicleDigest(vin: String?) = vin?.takeIf { it.matches(Regex("[A-HJ-NPR-Z0-9]{17}")) && it.toSet().size >= 3 }
            ?.let { digest("vehicle|$it") }
    }
}

internal fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .joinToString("") { hex(it.toInt() and 255) }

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

internal class VehicleMatch(val summary: String, val protocol: String, val pages: List<SupportPage>,
                            val pair: Pairing?, val advertised: Set<Int>, older: Pairing? = null) {
    val commands = advertised.map { "01"+hex(it) }.toSet()
    // Also set for older protocols, where pair stays empty.
    val known = pair ?: older
    val identity = known?.vehicleId?.let { VehicleIdentity.Vin(it) } ?: VehicleIdentity.Provisional(
        if (known?.adapterId != null && known.firmware.isNotBlank())
            ConfirmationScope(known.adapterId,known.firmware,protocol,known.ecu,known.calibration,pages)
        else null
    )
    // One car with one adapter. A change in any part starts again with no confirmation and no
    // earlier replies. Null when the scanner could not be identified.
    val scopeKey = known?.takeIf { it.adapterId != null && it.firmware.isNotBlank() }?.let { k ->
        digest(listOf(k.vehicleId,k.adapterId,k.firmware,protocol,k.ecu,k.calibration,
            pages.map { Triple(it.responder,it.base,it.bits) }.sortedBy { it.second }).joinToString("|"))
    }

    fun describe() = buildString {
        appendLine(when (identity) {
            is VehicleIdentity.Vin -> "Vehicle identified by VIN"
            is VehicleIdentity.Provisional -> "Provisional vehicle · connection only"
        })
        val readable = pages.flatMap { page -> page.pids.filter { it in names }.map { page.responder to "01"+hex(it) } }
        for ((source,entries) in readable.distinct().groupBy({ it.first },{ it.second }))
            appendLine("Advertised references · ${source ?: "unknown source"} · " + entries.sorted().joinToString())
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
    val bus = protocol.trim().uppercase().removePrefix("A")
    val older = if (single == null || bus !in setOf("1","2","3","4","5")) null else
        Pairing.identifySerial(address,firmware,bus,single) { exchange(it,true) }
    return VehicleMatch(summary,bus,pages.toList(),pair,advertised.toSet(),older)
}

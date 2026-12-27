package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Fact
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.Origin
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.core.over
import com.avirup.elmobd.vehicles.VehicleEcu
import com.avirup.elmobd.vehicles.VehicleFile

// One value that can be read, and where. "source" says how the app knows that. "confirmed" is false for a
// file's value that nobody has compared with a known one.
class Capability internal constructor(
    val ecu: String, val measurement: Measurement, val request: RequestItem, val source: Source, val confirmed: Boolean
)

// Combines the car's answers with the file that the driver chose. The car decides wherever it has answered.
class CapabilityResolver(private val standard: MeasurementCatalogue = MeasurementCatalogue.standard) {
    fun resolve(found: DiscoveryResult, file: VehicleFile? = null): List<Capability> = buildList {
        val protocol = (found.protocol as? Evidence.Known)?.value
        // A file for another protocol describes another car, so only its name and engine details can be used.
        val listed = file?.takeIf { protocol != null && it.protocol == protocol }?.ecus.orEmpty().associateBy { it.address }
        for (ecu in found.ecus) {
            val own = standard(found, ecu, listed[ecu])
            addAll(own)
            listed[ecu]?.let { addAll(special(it, own.map { known -> known.measurement.id }.toSet())) }
        }
    }

    private fun standard(found: DiscoveryResult, ecu: String, listed: VehicleEcu?) = buildList {
        for (pid in standard.pids) {
            val file = if (listed != null && pid in listed.supports)
                Evidence.listed(Origin(Fact.Support(found.vehicle, ecu, pid), Source.VehicleFile)) else Evidence.NotAsked
            val support = found.support(ecu, pid).over(file)
            if (support !is Evidence.Known) continue
            for (value in standard.layout(pid)?.fields.orEmpty())
                add(Capability(ecu, value, RequestItem.standard(pid), support.origin.source, confirmed = true))
        }
    }

    // The standard reading is preferred, because its meaning is certain.
    private fun special(ecu: VehicleEcu, known: Set<String>) = buildList {
        for (read in ecu.reads) for (value in read.layout.fields) {
            if (value.id !in known) add(Capability(ecu.address, value, read.request, Source.VehicleFile, value.id in read.confirmed))
        }
    }
}

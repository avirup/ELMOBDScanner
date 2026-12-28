package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Fact
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.Origin
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.core.over
import com.avirup.elmobd.vehicles.VehicleFile

// One value that can be read, and where. "source" says how the app knows that. "confirmed" is false for a
// file's value that nobody has compared with a known one.
class Capability internal constructor(
    internal val vehicle: VehicleScope, internal val protocol: Protocol,
    val ecu: String, val measurement: Measurement, val request: RequestItem, internal val layout: Measurement.Layout,
    val source: Source, val confirmed: Boolean
)

// Combines the car's answers with the file that the driver chose. The car decides wherever it has answered.
class CapabilityResolver(private val standard: MeasurementCatalogue = MeasurementCatalogue.standard) {
    fun resolve(found: DiscoveryResult, file: VehicleFile? = null): List<Capability> = buildList {
        val protocol = (found.protocol as? Evidence.Known)?.value ?: return@buildList
        // A file for another protocol describes another car, so only its name and engine details can be used.
        val listed = file?.takeIf { it.protocol == protocol }?.ecus.orEmpty().associateBy { it.address }
        for (ecu in found.ecus) {
            val model = listed[ecu]
            val unavailable = mutableSetOf<String>()
            for ((pid, layout) in standard.layouts) {
                val assumed = if (model != null && pid in model.supports)
                    Evidence.listed(Origin(Fact.Support(found.vehicle, ecu, pid), Source.VehicleFile)) else Evidence.NotAsked
                val support = found.support(ecu, pid).over(assumed)
                if (model != null && support is Evidence.Unsupported) layout.fields.mapTo(unavailable) { it.id }
                if (support !is Evidence.Known) continue
                val request = RequestItem.standard(pid)
                for (field in layout.fields) add(Capability(found.vehicle, protocol, ecu, field, request, layout, support.origin.source, confirmed = true))
            }

            // A missing page cannot establish that the standard reading is absent.
            for (read in model?.reads.orEmpty()) for (field in read.layout.fields) {
                if (standard.find(field.id) != null && field.id !in unavailable) continue
                add(Capability(found.vehicle, protocol, ecu, field, read.request, read.layout, Source.VehicleFile, field.id in read.confirmed))
            }
        }
    }
}

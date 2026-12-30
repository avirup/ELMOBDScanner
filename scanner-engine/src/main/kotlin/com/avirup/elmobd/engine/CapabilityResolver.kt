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
import com.avirup.elmobd.vehicles.VehicleEcu
import com.avirup.elmobd.vehicles.VehicleFile

// One value that can be read, and where. "source" says how the app knows that. "confirmed" is false for a
// file's value that nobody has compared with a known one.
class Capability internal constructor(
    internal val vehicle: VehicleScope, internal val protocol: Protocol,
    val ecu: String, val measurement: Measurement, val request: RequestItem, internal val layout: Measurement.Layout,
    val source: Source, val confirmed: Boolean, internal val file: VehicleFile? = null
) {
    val key = ValueKey(ecu, measurement.id)
    internal val fact = Fact.Live(vehicle, ecu, measurement.id)
}

// The file fills in only what the car has not answered.
internal fun DiscoveryResult.offer(ecu: String, pid: Int, model: VehicleEcu?): Evidence<Boolean> = support(ecu, pid).over(
    if (model != null && pid in model.supports) Evidence.listed(Origin(Fact.Support(vehicle, ecu, pid), Source.VehicleFile))
    else Evidence.NotAsked)

// Combines the car's answers with the vehicle file in use. The car decides wherever it has answered.
internal class CapabilityResolver(private val standard: MeasurementCatalogue = MeasurementCatalogue.standard) {
    private val requests = standard.pids.associateWith(RequestItem::standard)

    private var previous: DiscoveryResult? = null
    private var previousFile: VehicleFile? = null
    private var byEcu = emptyMap<String, List<Capability>>()

    fun resolve(found: DiscoveryResult, file: VehicleFile? = null): List<Capability> {
        val protocol = (found.protocol as? Evidence.Known)?.value ?: return emptyList()
        val model = file?.takeIf { it.protocol == protocol }
        val before = previous?.takeIf { model === previousFile }
        byEcu = found.ecus.associateWith { ecu ->
            byEcu[ecu]?.takeIf { before != null && found.samePages(before, ecu) }
                ?: resolveEcu(found, protocol, ecu, model)
        }
        previous = found
        previousFile = model
        return buildList { byEcu.values.forEach { addAll(it) } }
    }

    private fun resolveEcu(found: DiscoveryResult, protocol: Protocol, ecu: String, file: VehicleFile?) = buildList {
        val model = file?.ecus?.find { it.address == ecu }
        val unavailable = mutableSetOf<String>()
        for ((pid, layout) in standard.layouts) {
            val support = found.offer(ecu, pid, model)
            if (model != null && support is Evidence.Unsupported) layout.fields.mapTo(unavailable) { it.id }
            if (support !is Evidence.Known) continue
            val request = requests.getValue(pid)
            for (field in layout.fields) add(Capability(found.vehicle, protocol, ecu, field, request, layout, support.origin.source, confirmed = true, file = file?.takeIf { support.origin.source == Source.VehicleFile }))
        }

        // A missing page cannot establish that the standard reading is absent.
        for (read in model?.reads.orEmpty()) for (field in read.layout.fields) {
            if (standard.find(field.id) != null && field.id !in unavailable) continue
            add(Capability(found.vehicle, protocol, ecu, field, read.request, read.layout, Source.VehicleFile, field.id in read.confirmed, file))
        }
    }
}

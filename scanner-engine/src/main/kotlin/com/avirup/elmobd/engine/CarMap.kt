package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.vehicles.VehicleEcu
import com.avirup.elmobd.vehicles.VehicleFile

// A standard reading that an ECU offers. "values" is empty when the app has no formula for it.
class MapReading(val request: RequestItem, val values: List<Measurement>, val source: Source)

// A block of the car maker, known from the vehicle file. "checked" holds the values that were compared with a
// known one on a real car.
class MapBlock(val request: RequestItem, val bytes: Int, val checked: List<Measurement>, val unchecked: List<Measurement>)

// "answered" is false for what is only saved. "complete" is false while a part of the ECU's list is missing.
class MapEcu(val address: String, val name: String?, val main: Boolean, val answered: Boolean, val complete: Boolean,
             val readings: List<MapReading>, val blocks: List<MapBlock>) {
    val decoded get() = readings.filter { it.values.isNotEmpty() }
    val undecoded get() = readings.filter { it.values.isEmpty() }
}

// Everything a car offers, also what the app cannot decode. Capabilities hold only what can be shown as a value.
// Made from what the car already said, so it never asks the car.
class CarMap(val ecus: List<MapEcu>) {
    companion object {
        private val pages = 0..0xE0 step 0x20

        // The first use reads a data file. Keep it away from the UI thread.
        fun of(found: DiscoveryResult, mainEcu: String? = null, file: VehicleFile? = null,
               standard: MeasurementCatalogue = MeasurementCatalogue.standard): CarMap {
            val model = file?.takeIf { it.protocol == (found.protocol as? Evidence.Known)?.value }
            // An ECU of the file that this car never showed is left out.
            return CarMap((found.ecus + found.described).sortedWith(compareBy({ it != mainEcu }, { it })).map { ecu ->
                read(found, ecu, ecu == mainEcu, model?.ecus?.find { it.address == ecu }, standard)
            })
        }

        private fun read(found: DiscoveryResult, ecu: String, main: Boolean, model: VehicleEcu?, standard: MeasurementCatalogue): MapEcu {
            val listed = pages.flatMap { (found.page(ecu, it) as? Evidence.Known)?.value?.pids.orEmpty() } + model?.supports.orEmpty()
            val readings = listed.toSortedSet().mapNotNull { pid ->
                val support = found.offer(ecu, pid, model) as? Evidence.Known ?: return@mapNotNull null
                MapReading(RequestItem.standard(pid), standard.layouts[pid]?.fields.orEmpty(), support.origin.source)
            }
            val blocks = model?.reads.orEmpty().map { read ->
                val (checked, unchecked) = read.layout.fields.partition { it.id in read.confirmed }
                MapBlock(read.request, read.layout.bytes, checked, unchecked)
            }
            return MapEcu(ecu, model?.name, main, ecu in found.ecus, complete(found, ecu), readings, blocks)
        }

        // Each page announces the next one.
        private fun complete(found: DiscoveryResult, ecu: String): Boolean {
            var page: Int? = 0
            while (page != null) page = (found.page(ecu, page) as? Evidence.Known ?: return false).value.nextPage
            return true
        }
    }
}

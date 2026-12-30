package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.vehicles.ValuePlace
import com.avirup.elmobd.vehicles.VehicleFile

enum class HiddenResult { Found, OtherPlace, NotFound, NotTested }

// One value whose place is certain, and where the profiles would have put it. "found" is null without a match.
class HiddenValue(val id: String, val name: String, val place: ValuePlace, val found: ValuePlace?, val follows: Follows?, val result: HiddenResult)

// The first stage of the hidden readings experiment. The profiles see none of these answers. They come from the vehicle
// file, or from blocks that repeat a standard reading under a new number, which many newer cars have.
fun hiddenCheck(file: VehicleFile?, profiles: Profiles, recorded: Set<Pair<String, String>>): List<HiddenValue> {
    val answers = listed(file) + repeated(recorded)
    return answers.map { (field, place) ->
        val known = profiles.known.find { it.measurement.id == field.id }
        val best = profiles.matching(field.id).firstOrNull()
        // A reading can be at several places, and each of them is right.
        val right = answers.filter { it.first.id == field.id }.map { it.second }
        val result = when {
            (place.ecu to place.wire) !in recorded || known == null || !known.tells -> HiddenResult.NotTested
            best == null -> HiddenResult.NotFound
            best.value.places.any { it in right } -> HiddenResult.Found
            else -> HiddenResult.OtherPlace
        }
        HiddenValue(field.id, field.name, place, best?.value?.let { if (place in it.places) place else it.place },
            best?.follows?.find { it.known.measurement.id == field.id }, result)
    }
}

private fun listed(file: VehicleFile?): List<Pair<Measurement, ValuePlace>> = file?.ecus.orEmpty().flatMap { ecu -> ecu.reads.flatMap { read ->
    read.layout.fields.filter { it.id in read.confirmed && it.unit != null }.map { it to ValuePlace(ecu.address, read.request.wire, it.bit, it.width, it.littleEndian) }
} }

private fun repeated(recorded: Set<Pair<String, String>>): List<Pair<Measurement, ValuePlace>> = recorded.filter { (_, wire) -> wire.length == 6 && wire.startsWith("22F4") }
    .sortedBy { it.second }.flatMap { (ecu, wire) ->
        MeasurementCatalogue.standard.layouts[wire.drop(4).toInt(16)]?.fields.orEmpty().filter { it.unit != null }
            .map { it to ValuePlace(ecu, wire, it.bit, it.width, it.littleEndian) }
    }

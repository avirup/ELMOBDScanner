package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.ValuePlace
import com.avirup.elmobd.vehicles.VehicleFile

enum class HiddenResult { Found, OtherPlace, NotFound, NotTested }

// One value that the vehicle file confirms, and where the profiles would have put it. "found" is null without a match.
class HiddenValue(val id: String, val name: String, val place: ValuePlace, val found: ValuePlace?, val follows: Follows?, val result: HiddenResult)

// The first stage of the hidden readings experiment. The profiles never see the vehicle file, so its confirmed values
// that also exist as a standard reading are sealed answers.
fun hiddenCheck(file: VehicleFile, profiles: Profiles, recorded: Set<Pair<String, String>>): List<HiddenValue> =
    file.ecus.flatMap { ecu -> ecu.reads.flatMap { read ->
        read.layout.fields.filter { it.id in read.confirmed && it.unit != null }.mapNotNull { field ->
            val place = ValuePlace(ecu.address, read.request.wire, field.bit, field.width, field.littleEndian)
            val known = profiles.known.find { it.measurement.id == field.id }
            val best = profiles.matching(field.id).firstOrNull()
            val result = when {
                (ecu.address to read.request.wire) !in recorded || known == null || !known.tells -> HiddenResult.NotTested
                best == null -> HiddenResult.NotFound
                place in best.value.places -> HiddenResult.Found
                else -> HiddenResult.OtherPlace
            }
            HiddenValue(field.id, field.name, place, best?.value?.let { if (place in it.places) place else it.place },
                best?.follows?.find { it.known.measurement.id == field.id }, result)
        }
    } }

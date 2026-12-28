package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.MeasuredValue
import kotlinx.serialization.json.*
import kotlin.test.*

// Both suites load the packaged files. Expected values are independent of the decoder.
object BundledTestData {
    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/$name")) { name }
        .bufferedReader().use { it.readText() }

    val examples = Json.parseToJsonElement(resource("vehicle-examples.json")).jsonObject
    val files = examples.keys.map { id ->
        VehicleFileReader().read(resource("vehicles/$id.json")).also { assertEquals(id, it.id) }
    }

    fun ecu(file: VehicleFile, ecu: VehicleEcu) = examples.getValue(file.id).jsonObject
        .getValue("ecus").jsonObject.getValue(ecu.address).jsonObject

    fun samples(file: VehicleFile, ecu: VehicleEcu, read: VehicleRead) =
        ecu(file, ecu).getValue("reads").jsonObject.getValue(read.request.wire).jsonArray

    fun bytes(sample: JsonElement) = sample.jsonObject.getValue("bytes").jsonPrimitive.content.chunked(2).map { it.toInt(16) }

    fun checkValues(sample: JsonElement, actual: (String) -> MeasuredValue?) {
        for ((id, entry) in sample.jsonObject.getValue("values").jsonObject) {
            val expected = entry.jsonPrimitive
            val value = actual(id)
            if (expected.isString || expected is JsonNull)
                assertEquals(expected.contentOrNull, assertIs<MeasuredValue.Code>(value, id).label, id)
            else assertEquals(expected.double, assertIs<MeasuredValue.Number>(value, id).value, 0.001, id)
        }
    }
}

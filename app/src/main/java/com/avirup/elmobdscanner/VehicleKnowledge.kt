package com.avirup.elmobdscanner

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken

// Metadata may evolve independently. A new decoding operation requires a schema change.
private fun JsonReader.node(depth: Int = 0): JsonElement {
    require(depth <= 12) { "JSON nested too deeply" }
    return when (peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().also {
            beginObject()
            while (hasNext()) {
                val name = nextName()
                require(!it.has(name)) { "Duplicate JSON property" }
                it.add(name, node(depth + 1))
            }
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().also {
            beginArray()
            while (hasNext()) it.add(node(depth + 1))
            endArray()
        }
        JsonToken.NUMBER -> JsonPrimitive(nextString().toDouble().also { require(it.isFinite()) })
        JsonToken.STRING -> JsonPrimitive(nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(nextBoolean())
        JsonToken.NULL -> { nextNull(); JsonNull.INSTANCE }
        else -> error("Expected JSON value")
    }
}

private fun JsonObject.str(key: String): String {
    val v = get(key)
    require(v is JsonPrimitive && v.isString && v.asString.length in 1..160 &&
        v.asString.none { it.isISOControl() } && v.asString.isNotBlank()) { "Invalid $key" }
    return v.asString
}

private fun JsonObject.num(key: String): Double {
    val v = get(key)
    require(v is JsonPrimitive && v.isNumber) { "Expected number for $key" }
    return v.asDouble
}

private fun JsonObject.int(key: String, range: IntRange = 1..Int.MAX_VALUE): Int {
    val n = num(key)
    require(n.toInt().toDouble() == n && n.toInt() in range) { "Invalid $key" }
    return n.toInt()
}

private val identifier = Regex("[a-z][a-z0-9_.-]{1,63}")

internal data class ReferenceRule(val pid: String, val tolerance: Double, val skewMs: Int, val conditions: Set<String>)
internal val evidenceConditions = setOf("cold","warm-idle","raised-rpm","moving","acceleration","steady","accessory","overrun")

internal data class KnowledgeField(
    val measurement: Measurement, val declared: Confidence, val length: Int,
    val bit: Int, val width: Int, val little: Boolean, val signed: Boolean,
    val lookup: Map<Long,String>, val validation: String, val blankFill: Int?, val reference: ReferenceRule?
) {
    val key get() = measurement.id + "@" + measurement.version
    fun sample(bytes: List<Int>, ecu: String): Reading {
        var n = 0L
        if (little) {
            for (i in width/8-1 downTo 0) n = n * 256 + bytes[bit/8+i]
        } else {
            for (i in bit until bit+width) n = n*2 + ((bytes[i/8] shr (7-i%8)) and 1)
        }
        if (signed && n >= (1L shl (width-1))) n -= 1L shl width
        val scale = requireNotNull(measurement.scale)
        val v = n * scale.multiplier / scale.divisor + scale.offset
        val quality = when {
            measurement.confidence == Confidence.Raw -> "unscaled"
            v !in requireNotNull(measurement.expectedRange) -> "out-of-range"
            lookup.isNotEmpty() && n !in lookup -> "unknown-code"
            else -> "experimental"
        }
        return Reading(key, ecu, lookup[n] ?: v.toString(), measurement.unit, quality)
    }
}

internal class VehicleKnowledge(
    val json: String, val id: String, val version: Int, val source: String, val licence: String,
    val bus: String, val ecu: String, val calibration: String, val vehicle: String?,
    val fields: List<KnowledgeField>
) {
    val target = listOf(bus, ecu, calibration, vehicle.orEmpty()).joinToString("|")
    val catalogue = DefinitionPackage(id,version,fields.map { it.measurement })
    val tag = "$id@$version"
    private val blocks = fields.groupBy { it.measurement.request }

    fun matches(pair: Pairing?) = pair != null && pair.bus == bus && pair.ecu == ecu &&
        pair.calibration == calibration && (vehicle == null || pair.vehicleId == vehicle)

    // Passive only. A package can never put a request on the wire.
    fun decode(tx: Transaction, keepPayload: Boolean): Transaction? {
        val group = blocks[tx.command] ?: return null
        val prefix = "6" + tx.command.drop(1)
        val body = labMessage(tx.raw.removeSuffix(">"))?.takeIf { it.first == ecu }?.second
        val payload = body?.takeIf { it.startsWith(prefix) }?.drop(prefix.length)
        val error = when {
            tx.raw.isEmpty() -> if (tx.samples.any { it.quality == "Timeout" }) "timeout" else "missing"
            tx.raw.removeSuffix(">").trim().equals("NO DATA",true) -> "no-data"
            body?.startsWith("7F" + tx.command.take(2)) == true -> "negative"
            payload == null -> "unexpected-reply"
            payload.length != group.first().length*2 -> "layout-mismatch"
            group.first().blankFill?.let { fill -> payload == hex(fill).repeat(payload.length/2) } == true -> "blank-block"
            else -> null
        }
        val bytes = payload?.chunked(2)?.map { it.toInt(16) }.orEmpty()
        val rows = buildList {
            if (keepPayload && payload != null) add(Reading("Payload",ecu,payload,"hex","unscaled"))
            for (field in group) {
                if (field.measurement.confidence == Confidence.Unsupported) continue
                add(if (error == null) field.sample(bytes,ecu)
                    else Reading(field.key,ecu,"",field.measurement.unit,error))
            }
        }
        return tx.copy(command="DEF."+tx.command,raw="",samples=rows).takeIf { rows.isNotEmpty() }
    }

    companion object {
        const val LIMIT = 131072
        fun parse(json: String): VehicleKnowledge {
            require(json.toByteArray().size <= LIMIT) { "File exceeds 128 KiB" }
            val root = JsonReader(json.reader()).use {
                val value = it.node()
                require(it.peek() == JsonToken.END_DOCUMENT && value.isJsonObject) { "Expected one JSON object" }
                value.asJsonObject
            }
            require(root.int("schema") == 1 && root.int("minDecoder") == 1) { "Unsupported schema or decoder" }
            val id = root.str("id")
            require(identifier.matches(id) && id !in setOf("obd","hyundai.eon")) { "Invalid package ID" }
            val bus = root.str("protocol")
            val ecu = root.str("ecu")
            require(when(bus) {
                "6","8" -> ecu.matches(Regex("7E[89A-F]"))
                "7","9" -> ecu.matches(Regex("18DAF1[0-9A-F]{2}"))
                else -> false
            }) { "Unsupported CAN protocol or ECU" }
            val cal = root.str("calibration")
            require(cal.matches(Regex("[ -~]{1,80}")) && '|' !in cal && cal == cal.trim())
            val vehicle = if (root.has("vehicleId")) root.str("vehicleId").also {
                require(it.matches(Regex("[0-9A-F]{64}"))) { "Expected hashed vehicle ID" }
            } else null
            val list = root.get("fields")
            require(list is JsonArray && list.size() in 1..96) { "Expected 1–96 fields" }
            val fields = list.map { parseField(it.asJsonObject,id,cal) }
            require(fields.distinctBy { it.measurement.id }.size == fields.size) { "Duplicate field ID" }
            require(fields.groupBy { it.measurement.request }.values.all { block ->
                block.distinctBy { it.length to it.blankFill }.size == 1
            }) { "Conflicting payload lengths" }
            return VehicleKnowledge(json,id,root.int("version"),root.str("source"),root.str("licence"),
                bus,ecu,cal,vehicle,fields)
        }

        private fun parseField(f: JsonObject, pkg: String, cal: String): KnowledgeField {
            val id = f.str("id")
            val cmd = f.str("request")
            require(identifier.matches(id) && cmd.matches(Regex("21[0-9A-F]{2}|22[0-9A-F]{4}"))) {
                "Expected a field ID and a 21 or 22 read identifier"
            }
            require(listOf("script","formula","dependencies","command","prefix","ecu","expression").none(f::has)) {
                "Only direct fields with fixed response prefixes are supported"
            }
            val length = f.int("length",1..(64-cmd.length/2))
            val bit = f.int("bit",0 until length*8)
            val width = f.int("width",1..32)
            val order = f.str("order")
            require(bit+width <= length*8 && (order == "BE" ||
                order == "LE" && width%8 == 0 && bit%8 == 0)) { "Invalid bit layout for $id" }
            val sign = f.get("signed")
            require(sign is JsonPrimitive && sign.isBoolean) { "Expected signed boolean" }
            val scale = Scale(f.num("factor"), f.num("divisor"), f.num("offset"))
            require(scale.multiplier != 0.0 && scale.divisor > 0 &&
                listOf(scale.multiplier,scale.divisor,scale.offset).all { it == 0.0 || kotlin.math.abs(it) in 1e-12..1e12 })
            val range = f.num("min")..f.num("max")
            require(!range.isEmpty())
            val rank = Confidence.entries.singleOrNull { it.code == f.str("confidence") }
            require(rank in setOf(Confidence.VerifiedProprietary,Confidence.Experimental,Confidence.Raw,Confidence.Unsupported))
            val effective = if (rank == Confidence.VerifiedProprietary) Confidence.Experimental else requireNotNull(rank)
            val unit = f.str("unit")
            require(unit.matches(Regex("[a-zA-Z0-9°%µΩ/²³._ -]{1,24}")) && unit.first() !in " -")
            val table = if (!f.has("lookup")) emptyMap() else f.get("lookup").asJsonObject.let { obj ->
                require(obj.size() in 1..128 && scale == Scale())
                obj.keySet().associate { key ->
                    val label = obj.str(key)
                    require(key.toLong().toString() == key && label.first() !in "=+-@ " && label.length <= 48)
                    key.toLong() to label
                }
            }
            if (effective == Confidence.Raw) require(scale == Scale() && table.isEmpty())
            val lower = if (sign.asBoolean) -(1L shl (width-1)) else 0L
            require(table.keys.all { it in lower until lower + (1L shl width) }) { "Lookup outside field width" }
            val def = Measurement("local.$pkg:$id",cmd,f.str("label"),unit,(width+7)/8,
                f.int("freshnessMs",100..3600000),scale,confidence=effective,origin=Origin.Manufacturer,
                vehicles=cal,version=f.int("version"),expectedRange=range,
                type=if (table.isEmpty()) ValueType.Numeric else ValueType.Status,
                formula="bit $bit, $width bits $order × " + scale.multiplier + " / " + scale.divisor + " + " + scale.offset)
            val reference = if (!f.has("reference")) null else f.get("reference").asJsonObject.let { r ->
                val pid = r.str("pid")
                val standard = measurements[pid]
                require(standard!=null && pid.startsWith("01") && standard.type==ValueType.Numeric &&
                    standard.unit==unit && table.isEmpty() && effective==Confidence.Experimental) {
                    "Reference must be a numeric standard PID with matching units"
                }
                val tolerance = r.num("tolerance")
                val limits = requireNotNull(standard.expectedRange)
                require(tolerance>0 && tolerance < (limits.endInclusive-limits.start)/2) { "Invalid tolerance" }
                val conditions = r.get("conditions").asJsonArray.map {
                    require(it is JsonPrimitive && it.isString && it.asString in evidenceConditions)
                    it.asString
                }.toSet()
                require(conditions.size>=2) { "Specify at least two independent operating conditions" }
                ReferenceRule(pid,tolerance,r.int("skewMs",1..1000),conditions)
            }
            return KnowledgeField(def,requireNotNull(rank),length,bit,width,order=="LE",sign.asBoolean,
                table,f.str("validation"),if (f.has("blankFill")) f.int("blankFill",0..255) else null,reference)
        }
    }
}

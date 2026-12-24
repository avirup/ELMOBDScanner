package com.avirup.elmobdscanner.vehicles

// Format 2. One file describes one vehicle model for everyone. It never holds personal details.
// Parsing and matching only read the file. Nothing here can send a request to a car.

class VehicleFile internal constructor(
    val json: String, val id: String, val version: Int, val name: String,
    val source: String, val licence: String, val tested: Boolean,
    val covers: List<Cover>, val matches: List<MatchRule>, val engine: EngineFacts?,
    val modules: List<Module>, val requests: List<ReadRequest>, val fields: List<VehicleField>,
    val tests: List<TestPlan>, val notes: List<FileNote>
) {
    val tag get() = "$id@$version"
    // A draft describes a car but can never match one.
    val draft get() = matches.isEmpty()
    val status get() = fileStatus(draft, tested)
    fun request(id: String) = requests.single { it.id == id }
    fun module(id: String) = modules.single { it.id == id }
    fun fields(request: ReadRequest) = fields.filter { it.request == request.id }
}

internal fun fileStatus(draft: Boolean, tested: Boolean) =
    if (draft) "Draft" else if (tested) "Tried on a real car" else "Untested"

data class Cover(val make: String, val model: String, val from: Int?, val to: Int?,
                 val markets: List<String>, val engine: String?) {
    val years get() = when {
        from == null -> ""
        to == null -> "from $from"
        from == to -> "$from"
        else -> "$from–$to"
    }
    val label get() = listOf("$make $model", engine.orEmpty(), years).filter { it.isNotEmpty() }.joinToString(" · ")
}

// Either a list of known calibrations, or a request that must pass a parked check first.
data class MatchRule(val protocol: String, val ecu: String, val calibrations: Set<String>, val check: String?)

data class EngineFacts(val energy: String, val cc: Int?, val cylinders: Int?,
                       val airFuelRatio: Double?, val fuelKgPerLitre: Double?)

data class Module(val id: String, val name: String, val send: String, val reply: String,
                  val extended: String?, val optional: Boolean, val flowControl: Boolean)

data class ReadRequest(val id: String, val module: String, val read: String, val name: String,
                       val length: Int?, val blank: Set<Int>, val compareWith: List<String>, val private: Boolean)

enum class FieldType { Number, Status, Flags, Text }

data class Condition(val bit: Int, val width: Int, val equals: Long)

data class VehicleField(
    val id: String, val version: Int, val request: String, val label: String, val type: FieldType,
    val bit: Int, val width: Int, val little: Boolean, val signed: Boolean,
    val factor: Double, val divisor: Double, val offset: Double, val unit: String,
    val min: Double, val max: Double, val missing: Set<Long>, val names: Map<Long, String>,
    val condition: Condition?, val count: Int, val stepBits: Int,
    val confidence: String, val meaning: String?, val validation: String
)

enum class TestMode { Once, Compare, Markers, Drive }

data class TestPlan(val id: String, val title: String, val mode: TestMode, val requests: List<String>, val repeat: Int)

data class FileNote(val title: String, val text: String)

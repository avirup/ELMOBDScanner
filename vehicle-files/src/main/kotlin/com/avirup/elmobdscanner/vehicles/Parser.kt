package com.avirup.elmobdscanner.vehicles

import kotlin.math.abs

const val VEHICLE_FILE_LIMIT = 512 * 1024

// Additions that older apps cannot understand get a name here. None exist yet.
private val features = emptySet<String>()

private val fileId = Regex("[a-z][a-z0-9_.-]{1,63}")
private val partId = Regex("[a-z][a-z0-9_.-]{0,47}")
private const val ID = "lowercase letters, digits, dots, dashes or underscores, starting with a letter"
private val unitText = Regex("[a-zA-Z0-9°%µΩ²³][a-zA-Z0-9°%µΩ/²³._ -]{0,23}")

fun parseVehicleFile(bytes: ByteArray): VehicleFile {
    ensure(bytes.size <= VEHICLE_FILE_LIMIT) { "The file is larger than 512 KiB" }
    val text = try { bytes.decodeToString(throwOnInvalidSequence = true) } catch (_: Exception) { reject("The file is not UTF-8 text") }
    return parseVehicleFile(text)
}

fun parseVehicleFile(json: String): VehicleFile {
    ensure(json.toByteArray().size <= VEHICLE_FILE_LIMIT) { "The file is larger than 512 KiB" }
    val root = readObject(json)
    if (!root.has("format")) reject(if (root.has("schema"))
        "This is an older definition file. Import it under Vehicle knowledge" else "format: is missing")
    if (root.number("format") != 2.0) reject("This app reads format 2 only. Update the app or the file")
    if (root.has("needs")) root.texts("needs", 0..32).firstOrNull { it !in features }?.let {
        reject("The file needs '$it'. Update the app to use it")
    }
    val id = root.match("id", fileId, ID)
    val covers = root.parts("covers", 1..32) { p ->
        val years = if (p.has("years")) p.wholes("years", 1..2, 1980L..2100L).map { it.toInt() } else emptyList()
        if (years.size == 2 && years[0] > years[1]) p.fail("years", "must start with the earlier year")
        Cover(p.text("make", 40, true), p.text("model", 40, true), years.firstOrNull(), years.getOrNull(1),
            if (p.has("markets")) p.texts("markets", 1..32, 24) else emptyList(),
            if (p.has("engine")) p.text("engine", 60) else null)
    }
    val matches = root.parts("match", 0..64, ::matchRule)
    val modules = if (root.has("modules")) root.parts("modules", 0..16) { p ->
        Module(p.match("id", partId, ID), p.text("name", 60, true), p.text("send", 8), p.text("reply", 8),
            if (p.has("extended")) p.match("extended", Regex("[0-9A-F]{2}"), "two hexadecimal digits") else null,
            p.flag("optional"), p.flag("flowControl")).also { m ->
            val bus = Bus.entries.firstOrNull { it.send(m.send) } ?: p.fail("send", "${m.send} is not an allowed diagnostic address")
            // On older buses an ECU answers from the address it was called at.
            if (!bus.reply(m.reply) || bus != Bus.Serial && m.reply == m.send) p.fail("reply", "${m.reply} does not fit ${bus.title} at ${m.send}")
            if (bus == Bus.Serial && (m.extended != null || m.flowControl))
                p.fail(if (m.flowControl) "flowControl" else "extended", "applies to CAN only")
        }
    } else emptyList()
    unique("modules", modules.map { it.id })
    val requests = if (root.has("requests")) root.parts("requests", 0..256) { p -> request(p, modules) } else emptyList()
    unique("requests", requests.map { it.id })
    requests.groupBy { it.module to it.read }.values.firstOrNull { it.size > 1 }?.let {
        reject("requests: ${it[0].read} is listed twice for ${it[0].module}")
    }
    val fields = if (root.has("fields")) root.parts("fields", 0..1000) { p -> field(p, requests) } else emptyList()
    unique("fields", fields.map { it.id })
    // Several layouts may give the same reading, as long as each one says when it applies.
    fields.filter { it.meaning != null }.groupBy { it.meaning }.values.firstOrNull { g -> g.size > 1 && g.any { it.condition == null } }
        ?.let { reject("fields: '${it[0].meaning}' is used twice without 'when'") }
    ensure(fields.sumOf { it.count } <= 1000) { "fields: more than 1,000 including repeated items" }
    checkTargets(matches, modules, requests)
    val tests = if (root.has("tests")) root.parts("tests", 0..32) { p -> test(p, requests) } else emptyList()
    unique("tests", tests.map { it.id })
    val file = VehicleFile(json, id, root.whole("version", 1..999_999), root.text("name", 80, true),
        root.text("source", 1000), root.text("licence", 200), root.choice("tested", listOf("no", "yes")) == "yes",
        covers, matches, if (root.has("vehicle")) root.part("vehicle").let { p -> engine(p).also { p.finish() } } else null,
        modules, requests, fields, tests,
        if (root.has("notes")) root.parts("notes", 0..32) { FileNote(it.text("title", 80, true), it.text("text", 1000)) } else emptyList())
    ensure(!(file.draft && file.tested)) { "tested: a draft without a match cannot be marked as tested" }
    root.finish()
    return file
}

private fun unique(section: String, ids: List<String>) {
    ids.groupBy { it }.values.firstOrNull { it.size > 1 }?.let { reject("$section: '${it[0]}' is used twice") }
}

private fun matchRule(p: Part): MatchRule {
    val protocol = p.match("protocol", Regex("[1-9]"), "an ELM327 protocol number from 1 to 9")
    val bus = Bus.entries.single { protocol in it.protocols }
    val ecu = p.text("ecu", 8)
    if (!bus.ecu(ecu)) p.fail("ecu", "$ecu is not a reply address for ${bus.title}")
    val known = p.has("calibrations")
    val confirm = p.flag("confirm")
    if (known == confirm) p.fail("confirm", "use either calibrations or confirm, not both and not neither")
    return MatchRule(protocol, ecu,
        if (known) p.texts("calibrations", 1..64).onEach {
            if (it.any { c -> c !in ' '..'~' || c == '|' }) p.fail("calibrations", "must use plain characters")
        }.toSet() else emptySet(),
        if (confirm) p.text("check", 48) else null)
}

// Every address in one file belongs to the same kind of bus. The matched protocol then decides
// how each request is addressed. A car with a different bus needs its own file.
private fun checkTargets(matches: List<MatchRule>, modules: List<Module>, requests: List<ReadRequest>) {
    val buses = (matches.map { m -> Bus.entries.single { m.protocol in it.protocols } } +
        modules.map { m -> Bus.entries.first { it.send(m.send) } }).distinct()
    ensure(buses.size <= 1) { "match: a file cannot mix ${buses.joinToString(" and ") { it.title }}" }
    val exact = matches.flatMap { m -> m.calibrations.map { Triple(m.protocol, m.ecu, it) } }
    ensure(exact.toSet().size == exact.size) { "match: the same calibration is listed twice" }
    val loose = matches.filter { it.check != null }
    ensure(loose.distinctBy { it.protocol to it.ecu }.size == loose.size) { "match: two confirm entries for one address" }
    for (rule in loose) {
        val request = requests.find { it.id == rule.check } ?: reject("match: check '${rule.check}' is not a request in this file")
        ensure(request.length != null) { "match: check '${request.id}' needs a length" }
        ensure(!request.private) { "match: check '${request.id}' cannot be private" }
        ensure(modules.single { it.id == request.module }.reply == rule.ecu) { "match: check '${request.id}' must be answered by ${rule.ecu}" }
    }
}

private fun engine(p: Part): EngineFacts {
    val energy = p.choice("energy", listOf("petrol", "diesel", "gas", "hybrid", "electric"))
    val facts = EngineFacts(energy,
        if (p.has("engineCc")) p.whole("engineCc", 50..20000) else null,
        if (p.has("cylinders")) p.whole("cylinders", 1..16) else null,
        if (p.has("airFuelRatio")) p.number("airFuelRatio", 5.0..35.0) else null,
        if (p.has("fuelKgPerLitre")) p.number("fuelKgPerLitre", 0.3..1.2) else null)
    if (energy == "electric" && facts != EngineFacts(energy, null, null, null, null))
        p.fail("energy", "an electric car has no engine or fuel values")
    return facts
}

private fun request(p: Part, modules: List<Module>): ReadRequest {
    val module = p.text("module", 48)
    if (modules.none { it.id == module }) p.fail("module", "'$module' is not a module in this file")
    val read = p.text("read", 16)
    if (!readAllowed(read)) p.fail("read", "'$read' is not a read request this app allows")
    val length = if (p.has("length")) p.whole("length", 1..1024) else null
    return ReadRequest(p.match("id", partId, ID), module, read, p.text("name", 60, true), length,
        if (p.has("blank")) p.wholes("blank", 1..4, 0L..255L).map { it.toInt() }.toSet() else emptySet(),
        if (p.has("compareWith")) p.texts("compareWith", 1..8).onEach {
            // Support maps such as 0100 are not readings.
            if (!Regex("01[0-9A-F]{2}").matches(it) || it.drop(2).toInt(16) % 32 == 0)
                p.fail("compareWith", "'$it' is not a standard reading")
        } else emptyList(), p.flag("private"))
}

private fun field(p: Part, requests: List<ReadRequest>): VehicleField {
    val id = p.match("id", partId, ID)
    val request = p.text("request", 48).let { name -> requests.find { it.id == name } ?: p.fail("request", "'$name' is not a request in this file") }
    val bits = (request.length ?: p.fail("request", "'${request.id}' needs a length before it can have fields")) * 8
    val type = p.choice("type", listOf("number", "status", "flags", "text")).let { t -> FieldType.entries.single { it.name.lowercase() == t } }
    val bit = p.whole("bit", 0 until bits)
    val width = p.whole("width", 1..if (type == FieldType.Text) 512 else 32)
    if (bit + width > bits) p.fail("width", "runs past the end of a ${request.length}-byte reply")
    if (type == FieldType.Text && (bit % 8 != 0 || width % 8 != 0)) p.fail("bit", "text must use whole bytes")
    val number = type == FieldType.Number
    val little = type != FieldType.Text && p.has("order") && p.choice("order", listOf("BE", "LE")) == "LE"
    if (little && (bit % 8 != 0 || width % 8 != 0)) p.fail("order", "LE must use whole bytes")
    val top = (1L shl minOf(width, 32)) - 1
    val signed = number && p.flag("signed")
    val factor = if (number && p.has("factor")) p.number("factor") else 1.0
    val divisor = if (number && p.has("divisor")) p.number("divisor") else 1.0
    val offset = if (number && p.has("offset")) p.number("offset") else 0.0
    if (factor == 0.0 || abs(factor) !in 1e-12..1e12) p.fail("factor", "is out of range")
    if (divisor !in 1e-12..1e12) p.fail("divisor", "must be greater than zero")
    if (abs(offset) > 1e12) p.fail("offset", "is out of range")
    val min = if (number) p.number("min") else 0.0
    val max = if (number) p.number("max") else 0.0
    if (min > max) p.fail("min", "is greater than max")
    val confidence = p.choice("confidence", listOf("B", "D", "E"))
    if (confidence == "E" && (factor != 1.0 || divisor != 1.0 || offset != 0.0)) p.fail("confidence", "raw values cannot be scaled")
    val unit = if (number) p.match("unit", unitText, "a short unit such as rpm") else ""
    val names = when (type) {
        FieldType.Status -> p.names("states", 1..128, 0L..top)
        FieldType.Flags -> p.names("flags", 1..32, 0L until width.toLong())
        else -> emptyMap()
    }
    val meaning = if (p.has("meaning")) p.text("meaning") else null
    if (meaning != null) {
        val shared = sharedNames[meaning] ?: p.fail("meaning", "'$meaning' is not a shared name in this app")
        if (!number || unit != shared) p.fail("meaning", "$meaning must be a number in $shared")
    }
    val condition = if (p.has("when")) p.part("when").let { w ->
        val at = w.whole("bit", 0 until bits)
        val size = w.whole("width", 1..32)
        if (at + size > bits) w.fail("width", "runs past the end of the reply")
        Condition(at, size, w.whole("equals", 0L..(1L shl size) - 1)).also { w.finish() }
    } else null
    var count = 1
    var step = 0
    if (p.has("repeat")) p.part("repeat").let { r ->
        count = r.whole("count", 2..256)
        step = r.whole("stepBits", width..bits)
        if (little && step % 8 != 0) r.fail("stepBits", "LE must use whole bytes")
        if (type == FieldType.Text && step % 8 != 0) r.fail("stepBits", "text must use whole bytes")
        if (bit + step * (count - 1) + width > bits) r.fail("count", "runs past the end of the reply")
        r.finish()
    }
    if (meaning != null && count > 1) p.fail("meaning", "cannot be used with repeat")
    return VehicleField(id, p.whole("version", 1..999_999), request.id, p.text("label", 60, true), type, bit, width,
        little, signed, factor, divisor, offset, unit, min, max,
        if (type != FieldType.Text && p.has("missing")) p.wholes("missing", 1..8, 0L..top).toSet() else emptySet(),
        names, condition, count, step, confidence, meaning, p.text("validation", 500))
}

private fun test(p: Part, requests: List<ReadRequest>): TestPlan {
    val mode = p.choice("mode", listOf("once", "compare", "markers", "drive")).let { m -> TestMode.entries.single { it.name.lowercase() == m } }
    val used = p.texts("requests", 1..256).map { name -> requests.find { it.id == name } ?: p.fail("requests", "'$name' is not a request in this file") }
    if (mode != TestMode.Once && used.any { it.private }) p.fail("requests", "private reads are allowed only in a 'once' test")
    if (mode == TestMode.Compare && used.any { it.compareWith.isEmpty() }) p.fail("requests", "every read in a comparison needs compareWith")
    return TestPlan(p.match("id", partId, ID), p.text("title", 60, true), mode, used.map { it.id },
        if (p.has("repeat")) p.whole("repeat", 1..3) else 1)
}

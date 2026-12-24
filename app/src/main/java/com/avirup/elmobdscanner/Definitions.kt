package com.avirup.elmobdscanner

internal data class EngineSpec(val cc: Int, val cylinders: Int, val afr: Double, val kgPerLitre: Double) {
    fun firingHz(rpm: Double) = rpm * cylinders / 120
    fun massFlow(density: Double, rpm: Double) = density * cc / 1e6 * rpm / 120
    fun litresPerSecond(flow: Double, ve: Double) = flow * ve / 100 / afr / kgPerLitre
}

internal fun densityAt(map: Double, celsius: Double) = map / (.28705 * (celsius + 273.15))
internal fun vacuumAt(barometer: Double, map: Double) = barometer - map
internal fun distanceKm(start: Double, end: Double, seconds: Double) = (start + end) * seconds / 7200

internal val calculated = listOf(
    Measurement("intake.vacuum", "VAC", "Manifold vacuum", "kPa", 0, 300,
        confidence = Confidence.ValidatedCalculation, origin = Origin.Calculated,
        dependencies = setOf("010B","0133"), formula = "Barometer − MAP", expectedRange = -255.0..255.0),
    Measurement("trip.distance", "DIST", "Trip distance", "km", 0, 300,
        confidence = Confidence.ValidatedCalculation, origin = Origin.Calculated,
        dependencies = setOf("010D"), formula = "Integral of paired speed over sampled intervals"),
    Measurement("fuel.instantEconomy", "ECON", "Instant mileage", "km/L", 0, 300,
        confidence=Confidence.ValidatedCalculation, origin=Origin.Calculated,
        dependencies=setOf("010C","010D","015E"), formula="Speed / ECU fuel rate while moving"),
    Measurement("fuel.tripEconomy", "AVG", "Trip mileage", "km/L", 0, 1200,
        confidence=Confidence.ValidatedCalculation, origin=Origin.Calculated,
        dependencies=setOf("010C","010D","015E"), formula="Paired distance / paired ECU fuel volume"),
    Measurement("fuel.tripVolume", "USED", "Fuel used", "L", 0, 1200,
        confidence=Confidence.ValidatedCalculation, origin=Origin.Calculated,
        dependencies=setOf("010C","015E"), formula="Integral of measured ECU fuel rate"),
    Measurement("transmission.gear", "GEAR", "Gear", "", 0, 300,
        confidence = Confidence.ValidatedCalculation, origin = Origin.Calculated,
        dependencies = setOf("010C","010D"), formula = "Two consistent calibrated RPM / speed matches",
        type = ValueType.Numeric, expectedRange = 1.0..8.0)
).associateBy { it.request }

internal val outputs = measurements + calculated + mapOf(
    "0101.1" to measurements.getValue("0101").copy(id="emissions.readiness", label="Readiness",
        displayName="Readiness since clear", formula="Monitor support and completion bits"),
    "0114.1" to measurements.getValue("0114").copy(id="emissions.oxygenTrim1", label="Oxygen B1S1 trim",
        displayName="Oxygen B1S1 trim", unit="%", scale=measurements.getValue("0106").scale,
        formula="(B−128) × 100 / 128, FF unavailable", expectedRange=-100.0..99.21875)
)

internal data class DefinitionPackage(
    val id: String, val version: Int, val definitions: List<Measurement>,
    val engine: EngineSpec? = null, val fields: Map<String,List<Field>> = emptyMap(),
    val matches: (String, String, String?) -> Boolean = { _,_,_ -> false }
)

internal object Definitions {
    const val EON_CAL = "GSHA-CI48FS04500"
    val generic by lazy { DefinitionPackage("obd", 1, outputs.values.toList() + surveyDefinitions) }
    private val equivalents = mapOf(56 to "010C", 128 to "010B", 200 to "0105", 264 to "010F", 160 to "0111")
    private val voltage = Field("ECU voltage candidate",32,8,"V",factor=17.37,divisor=255.0)
    val injectionWords = List(3) { Field("Injection word ${it+1}",(22+2*it)*8,16,"counts",little=true) }
    val eon by lazy {
        val fields = hyundaiFields + ("2101" to (listOf(voltage) + hyundaiFields.getValue("2101") +
            Field("Throttle", 160, 8, "%", factor=100.0, divisor=255.0)))
        val catalogue = fields + ("2102" to fields.getValue("2102") + injectionWords) + moduleFields
        val entries = catalogue.flatMap { (cmd, group) ->
            group.mapIndexed { index, f ->
                val standard = if (cmd == "2101") equivalents[f.bit]?.let { measurements[it] } else null
                val rank = when {
                    standard != null -> Confidence.VerifiedProprietary
                    cmd == "2102" && f in injectionWords -> Confidence.Raw
                    cmd in setOf("2105","2113","2114") -> Confidence.Unsupported
                    cmd == "2101" && f.bit in setOf(40,48,272) || cmd == "2102" && f.bit == 48 -> Confidence.Unsupported
                    else -> Confidence.Experimental
                }
                Measurement(standard?.id ?: "hyundai.eon.$cmd.${f.bit}.$index", cmd, f.label, f.unit,
                    (f.width+7)/8, standard?.intervalMs ?: 3000, confidence=rank,
                    origin=Origin.Manufacturer, vehicles="Hyundai Eon", expectedRange=standard?.expectedRange,
                    formula="bit ${f.bit}, ${f.width} bits, ${if (f.little) "LE" else "BE"} × ${f.factor} / ${f.divisor} + ${f.offset}")
            }
        }
        val flags = listOf("AC activity","Cooling fan").mapIndexed { i, label ->
            Measurement(if (i == 0) "hvac.ac" else "engine.fan", "2104", label, "0/1", 1, 3000,
                confidence=Confidence.Experimental, origin=Origin.Manufacturer, vehicles="Hyundai Eon",
                formula=if (i == 0) "Byte 4 equals 27 hex" else "Byte 4 equals 20 or 27 hex",
                expectedRange=0.0..1.0, type=ValueType.Status)
        }
        val raw = driveBlocks.map { cmd -> Measurement("hyundai.eon.raw.$cmd", cmd, "Block $cmd", "hex",
            0, 3000, confidence=Confidence.Raw, origin=Origin.Manufacturer, vehicles="Hyundai Eon",
            formula="Unscaled payload", type=ValueType.Bytes) }
        DefinitionPackage("hyundai.eon",1,entries + raw + flags + fuelOutputs.values,EngineSpec(814,3,13.5,.75),fields) { bus,ecu,cal ->
            bus.removePrefix("A") == eonTarget.bus && ecu == eonTarget.ecu && cal == eonTarget.calibration
        }
    }
    private val packages by lazy { listOf(eon) }
    fun resolve(bus: String, ecu: String, cal: String?) =
        packages.singleOrNull { it.matches(bus, ecu, cal) } ?: generic

    // Only consume existing, calibration-gated comparison traffic. No extra requests.
    fun alternatives(tx: Transaction): List<Transaction> {
        if (tx.command != "2101") return emptyList()
        val bytes = blockData(tx.command,tx.raw)?.takeIf { it.length == 76 }?.chunked(2)?.map { it.toInt(16) }
            ?: return emptyList()
        if (bytes.all { it == 0 } || bytes.all { it == 255 }) return emptyList()
        return eon.fields.getValue(tx.command).mapNotNull { f ->
            val key = equivalents[f.bit] ?: return@mapNotNull null
            val def = measurements.getValue(key)
            val reading = f.decode(bytes, "7E8") ?: return@mapNotNull null
            val n = reading.value.toDoubleOrNull() ?: return@mapNotNull null
            if (n !in requireNotNull(def.expectedRange)) return@mapNotNull null
            tx.copy(command=key, samples=listOf(reading.copy(signal=def.label, quality="valid")))
        }
    }
}

// One processor for preview and logging. Never integrate across a disconnected interval.
internal class DerivedStream {
    private data class Point(val ms: Long, val value: Double, val ecu: String)
    private var baro: Point? = null
    private var speed: Point? = null
    private var distance = 0.0
    private val economy = DirectFuel()
    fun gap() { baro = null; speed = null; economy.gap() }

    fun process(tx: Transaction, trip: Boolean): List<Transaction> = buildList {
        accept(tx)?.takeIf { trip || it.command != "DIST" }?.let(::add)
        if (tx.command == "010C" || tx.command == "010D" || tx.command == "015E") addAll(economy.process(tx,trip))
    }
    fun accept(tx: Transaction): Transaction? {
        val id = when (tx.command) {
            "010B", "0133" -> "VAC"
            "010D" -> "DIST"
            else -> return null
        }
        val reading = tx.samples.singleOrNull()?.takeIf { it.quality == "valid" }
        val point = reading?.value?.toDoubleOrNull()?.let { Point(tx.endMs,it,reading.source) }
        val result = when (tx.command) {
            "0133" -> {
                baro = point
                if (point != null) return null
                null
            }
            "010B" -> baro?.takeIf { point != null && point.ecu == it.ecu &&
                tx.endMs-it.ms in 0..measurements.getValue("0133").expiryMs }?.let { vacuumAt(it.value,point!!.value) }
            else -> {
                val old = speed
                speed = point
                if (old != null && point != null && old.ecu == point.ecu && point.ms-old.ms in 1..10000)
                    distance += distanceKm(old.value, point.value, (point.ms-old.ms)/1000.0)
                if (point != null) distance else null
            }
        }
        return tx.calculation(id,result)
    }
}

internal val tripOnly = setOf("DIST","AVG","USED")

private fun Transaction.calculation(id: String, value: Double?): Transaction {
    val def = calculated.getValue(id)
    return copy(command=id,raw="",samples=listOf(Reading(def.label,"Calculated",
        value?.let(::number).orEmpty(),def.unit,if (value == null) "Unavailable" else "derived")))
}

// Integrate once per fuel sample. Distance and fuel in the ratio cover exactly
// the same intervals, including idling. Never interpolate across an outage.
internal class DirectFuel {
    private data class Point(val ms: Long, val ecu: String, val value: Double)
    private var speed: Point? = null
    private var rpm: Point? = null
    private var rate: Point? = null
    private var pairedSpeed: Double? = null
    private var litres = 0.0
    private var pairedLitres = 0.0
    private var km = 0.0
    private var owner: String? = null

    fun gap() { rpm = null; speed = null; rate = null; pairedSpeed = null }

    fun process(tx: Transaction, trip: Boolean): List<Transaction> = buildList {
        val r = tx.samples.singleOrNull()?.takeIf { it.quality == "valid" }
        val point = r?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
            ?.let { Point(tx.endMs,r.source,it) }
        if (tx.command == "010C") {
            if (point == null || point.value <= 0) gap() else rpm = point
            return@buildList
        }
        if (tx.command == "010D") {
            speed = point
            if (point == null) pairedSpeed = null
        } else {
            if (point != null && owner != null && point.ecu != owner) {
                litres = 0.0
                pairedLitres = 0.0
                km = 0.0
                gap()
            }
            val running = rpm
            if (running == null || running.ecu != point?.ecu || tx.endMs-running.ms !in 0..2000) {
                rate = null
                pairedSpeed = null
                if (trip) {
                    add(tx.calculation("USED",null))
                    add(tx.calculation("AVG",null))
                }
                add(tx.calculation("ECON",null))
                return@buildList
            }
            owner = point.ecu
            val prior = rate
            val previousSpeed = pairedSpeed
            rate = point
            val currentSpeed = speed?.takeIf { point.ecu == it.ecu &&
                point.ms - it.ms in 0..1500 }?.value
            pairedSpeed = currentSpeed
            if (trip && prior != null && point.ms-prior.ms in 1..4000) {
                val seconds = (point.ms-prior.ms)/1000.0
                val volume = (prior.value+point.value)*seconds/7200.0
                litres += volume
                if (previousSpeed != null && currentSpeed != null) {
                    km += distanceKm(previousSpeed,currentSpeed,seconds)
                    pairedLitres += volume
                }
            }
            if (trip) {
                add(tx.calculation("USED",litres))
                add(tx.calculation("AVG",if (pairedLitres>0) km/pairedLitres else null))
            }
        }
        val v = speed
        val f = rate
        if (f != null || tx.command == "015E") {
            val economy = if (f != null && v != null && v.ecu == f.ecu && v.value > 0 && f.value > 0 &&
                tx.endMs-v.ms in 0..1500 && tx.endMs-f.ms in 0..2500) v.value/f.value else null
            add(tx.calculation("ECON",economy))
        }
    }
}

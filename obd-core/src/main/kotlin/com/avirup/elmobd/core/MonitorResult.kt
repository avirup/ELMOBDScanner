package com.avirup.elmobd.core

// One result of a test that the car runs by itself, with the limits it must keep. The number of a test has no
// general meaning, so only the part that was tested has a name.
class MonitorResult private constructor(val monitor: Int, val test: Int, scaling: Int, raw: List<Int>) {
    private val unit = MonitorUnit.of(scaling)
    val name: String = nameOf(monitor)
    val value: Double
    val low: Double
    val high: Double
    // Null when the unit is not known. The numbers are then the car's own counts.
    val unitText: String? get() = unit?.text
    // Null when the test has not finished since the codes were cleared. The car then sends only zeros.
    val passed: Boolean?

    init {
        // Known units above this mark hold negative numbers too. So do unknown ones.
        val all = raw.chunked(2).map { (first, second) ->
            val word = first * 256 + second
            if (scaling >= SIGNED && word > 0x7FFF) word - 0x10000 else word
        }
        fun shown(number: Int) = if (unit == null) number.toDouble() else number * unit.factor + unit.offset
        value = shown(all[0])
        low = shown(all[1])
        high = shown(all[2])
        passed = if (all.all { it == 0 }) null else all[0] in all[1]..all[2]
    }

    companion object {
        // Monitor, test and unit in one byte each, then the value and both limits in two bytes each.
        private const val RECORD = 9
        private const val SIGNED = 0x80

        internal fun fits(bytes: List<Int>, monitor: Int) =
            bytes.isNotEmpty() && bytes.size % RECORD == 0 && bytes.chunked(RECORD).all { it[0] == monitor }

        // The data of one monitor, as DiagnosticCommands.monitor returns it.
        fun list(monitor: Int, bytes: List<Int>): List<MonitorResult> {
            require(fits(bytes, monitor))
            bytes.requireBytes()
            return bytes.chunked(RECORD).map { MonitorResult(it[0], it[1], it[2], it.subList(3, RECORD)) }
        }

        private fun nameOf(id: Int): String {
            fun bank(first: Int) = "bank ${id - first + 1}"
            fun sensor(first: Int) = "bank ${(id - first) / 4 + 1} sensor ${(id - first) % 4 + 1}"
            return when (id) {
                in 0x01..0x10 -> "Oxygen sensor, ${sensor(0x01)}"
                in 0x21..0x24 -> "Catalyst, ${bank(0x21)}"
                in 0x31..0x34 -> "Exhaust gas recirculation, ${bank(0x31)}"
                in 0x35..0x38 -> "Valve timing, ${bank(0x35)}"
                0x39 -> "Fuel vapour leak, cap off or 0.150 inch"
                0x3A -> "Fuel vapour leak, 0.090 inch"
                0x3B -> "Fuel vapour leak, 0.040 inch"
                0x3C -> "Fuel vapour leak, 0.020 inch"
                0x3D -> "Purge flow"
                in 0x41..0x50 -> "Oxygen sensor heater, ${sensor(0x41)}"
                in 0x61..0x64 -> "Heated catalyst, ${bank(0x61)}"
                in 0x71..0x74 -> "Secondary air ${id - 0x70}"
                in 0x81..0x84 -> "Fuel system, ${bank(0x81)}"
                in 0x85..0x86 -> "Boost pressure, ${bank(0x85)}"
                in 0x90..0x91 -> "NOx absorber, ${bank(0x90)}"
                in 0x98..0x99 -> "NOx catalyst, ${bank(0x98)}"
                0xA1 -> "Misfire, all cylinders"
                in 0xA2..0xAD -> "Misfire, cylinder ${id - 0xA1}"
                else -> "Monitor %02X".format(id)
            }
        }
    }
}

// How SAE J1979 turns the counts of one result into a unit. Compared with the table in python-OBD 0.7.3.
internal class MonitorUnit private constructor(val text: String, val factor: Double, val offset: Double = 0.0) {
    companion object {
        fun of(id: Int): MonitorUnit? = all[id]

        private val all = mapOf(
            0x01 to MonitorUnit("counts", 1.0), 0x02 to MonitorUnit("counts", 0.1), 0x03 to MonitorUnit("counts", 0.01),
            0x04 to MonitorUnit("counts", 0.001), 0x05 to MonitorUnit("counts", 0.0000305), 0x06 to MonitorUnit("counts", 0.000305),
            0x07 to MonitorUnit("rpm", 0.25), 0x08 to MonitorUnit("km/h", 0.01), 0x09 to MonitorUnit("km/h", 1.0),
            0x0A to MonitorUnit("mV", 0.122), 0x0B to MonitorUnit("V", 0.001), 0x0C to MonitorUnit("V", 0.01),
            0x0D to MonitorUnit("mA", 0.00390625), 0x0E to MonitorUnit("A", 0.001), 0x0F to MonitorUnit("A", 0.01),
            0x10 to MonitorUnit("ms", 1.0), 0x11 to MonitorUnit("ms", 100.0), 0x12 to MonitorUnit("s", 1.0),
            0x13 to MonitorUnit("mΩ", 1.0), 0x14 to MonitorUnit("Ω", 1.0), 0x15 to MonitorUnit("kΩ", 1.0),
            0x16 to MonitorUnit("°C", 0.1, -40.0), 0x17 to MonitorUnit("kPa", 0.01), 0x18 to MonitorUnit("kPa", 0.0117),
            0x19 to MonitorUnit("kPa", 0.079), 0x1A to MonitorUnit("kPa", 1.0), 0x1B to MonitorUnit("kPa", 10.0),
            0x1C to MonitorUnit("°", 0.01), 0x1D to MonitorUnit("°", 0.5), 0x1E to MonitorUnit("ratio", 0.0000305),
            0x1F to MonitorUnit("ratio", 0.05), 0x20 to MonitorUnit("ratio", 0.00390625), 0x21 to MonitorUnit("mHz", 1.0),
            0x22 to MonitorUnit("Hz", 1.0), 0x23 to MonitorUnit("kHz", 1.0), 0x24 to MonitorUnit("counts", 1.0),
            0x25 to MonitorUnit("km", 1.0), 0x26 to MonitorUnit("mV/ms", 0.1), 0x27 to MonitorUnit("g/s", 0.01),
            0x28 to MonitorUnit("g/s", 1.0), 0x29 to MonitorUnit("Pa/s", 0.25), 0x2A to MonitorUnit("kg/h", 0.001),
            0x2B to MonitorUnit("switches", 1.0), 0x2C to MonitorUnit("g/cylinder", 0.01), 0x2D to MonitorUnit("mg/stroke", 0.01),
            0x2F to MonitorUnit("%", 0.01), 0x30 to MonitorUnit("%", 0.001526), 0x31 to MonitorUnit("L", 0.001),
            0x33 to MonitorUnit("ratio", 0.00024414), 0x34 to MonitorUnit("min", 1.0), 0x35 to MonitorUnit("ms", 10.0),
            0x36 to MonitorUnit("g", 0.01), 0x37 to MonitorUnit("g", 0.1), 0x38 to MonitorUnit("g", 1.0),
            0x39 to MonitorUnit("%", 0.01, -327.68),
            0x81 to MonitorUnit("counts", 1.0), 0x82 to MonitorUnit("counts", 0.1), 0x83 to MonitorUnit("counts", 0.01),
            0x84 to MonitorUnit("counts", 0.001), 0x85 to MonitorUnit("counts", 0.0000305), 0x86 to MonitorUnit("counts", 0.000305),
            0x8A to MonitorUnit("mV", 0.122), 0x8B to MonitorUnit("V", 0.001), 0x8C to MonitorUnit("V", 0.01),
            0x8D to MonitorUnit("mA", 0.00390625), 0x8E to MonitorUnit("A", 0.001), 0x90 to MonitorUnit("ms", 1.0),
            0x96 to MonitorUnit("°C", 0.1), 0x99 to MonitorUnit("kPa", 0.1), 0x9C to MonitorUnit("°", 0.01),
            0x9D to MonitorUnit("°", 0.5), 0xA8 to MonitorUnit("g/s", 1.0), 0xA9 to MonitorUnit("Pa/s", 0.25),
            0xAD to MonitorUnit("mg/stroke", 0.01), 0xAE to MonitorUnit("mg/stroke", 0.1), 0xAF to MonitorUnit("%", 0.01),
            0xB0 to MonitorUnit("%", 0.003052), 0xB1 to MonitorUnit("mV/s", 2.0), 0xFC to MonitorUnit("kPa", 0.01),
            0xFD to MonitorUnit("kPa", 0.001), 0xFE to MonitorUnit("Pa", 0.25)
        )
    }
}

package com.avirup.elmobd.core

import kotlin.test.*

class MeasurementCatalogueTest {
    private val standard = MeasurementCatalogue.standard
    private fun value(pid: Int, id: String, vararg bytes: Int) =
        standard.values(pid, bytes.toList()).getValue(id)
    private fun number(pid: Int, id: String, vararg bytes: Int) =
        assertIs<MeasuredValue.Number>(value(pid, id, *bytes)).value

    @Test fun holds85Readings() = assertEquals(85, standard.pids.size)

    // The lowest and highest values are those of the public PID table, not worked out from the file.
    @Test fun everyNumberCoversItsPublishedRange() {
        val ranges = listOf(
            Triple(0x04, 0.0, 100.0), Triple(0x05, -40.0, 215.0), Triple(0x06, -100.0, 99.22), Triple(0x07, -100.0, 99.22),
            Triple(0x0A, 0.0, 765.0), Triple(0x0B, 0.0, 255.0), Triple(0x0C, 0.0, 16383.75), Triple(0x0D, 0.0, 255.0),
            Triple(0x0E, -64.0, 63.5), Triple(0x0F, -40.0, 215.0), Triple(0x10, 0.0, 655.35), Triple(0x11, 0.0, 100.0),
            Triple(0x1F, 0.0, 65535.0), Triple(0x21, 0.0, 65535.0), Triple(0x2E, 0.0, 100.0), Triple(0x2F, 0.0, 100.0),
            Triple(0x30, 0.0, 255.0), Triple(0x31, 0.0, 65535.0), Triple(0x33, 0.0, 255.0), Triple(0x42, 0.0, 65.535),
            Triple(0x43, 0.0, 25700.0), Triple(0x44, 0.0, 2.0), Triple(0x45, 0.0, 100.0), Triple(0x49, 0.0, 100.0),
            Triple(0x52, 0.0, 100.0), Triple(0x5C, -40.0, 215.0), Triple(0x5E, 0.0, 3276.75),
            Triple(0x08, -100.0, 99.22), Triple(0x09, -100.0, 99.22), Triple(0x22, 0.0, 5177.265), Triple(0x23, 0.0, 655350.0),
            Triple(0x2C, 0.0, 100.0), Triple(0x2D, -100.0, 99.22), Triple(0x3C, -40.0, 6513.5), Triple(0x3D, -40.0, 6513.5),
            Triple(0x3E, -40.0, 6513.5), Triple(0x3F, -40.0, 6513.5), Triple(0x46, -40.0, 215.0), Triple(0x47, 0.0, 100.0),
            Triple(0x48, 0.0, 100.0), Triple(0x4A, 0.0, 100.0), Triple(0x4B, 0.0, 100.0), Triple(0x4C, 0.0, 100.0),
            Triple(0x4D, 0.0, 65535.0), Triple(0x4E, 0.0, 65535.0), Triple(0x53, 0.0, 327.675), Triple(0x59, 0.0, 655350.0),
            Triple(0x5A, 0.0, 100.0), Triple(0x5B, 0.0, 100.0), Triple(0x5D, -210.0, 301.992), Triple(0x61, -125.0, 130.0),
            Triple(0x62, -125.0, 130.0), Triple(0x63, 0.0, 65535.0))
        for ((pid, low, high) in ranges) {
            val size = standard.widths(listOf(pid)).getValue(pid)
            for ((byte, expected) in listOf(0 to low, 255 to high)) {
                val found = standard.values(pid, List(size) { byte }).values.single()
                assertEquals(expected, assertIs<MeasuredValue.Number>(found).value, 0.005, "%02X".format(pid))
            }
        }
        // The rest are checked one by one below.
        assertEquals(setOf(0x01, 0x03, 0x12, 0x13, 0x1C, 0x1D, 0x32, 0x51) + (0x14..0x1B) + (0x24..0x2B) + (0x34..0x3B),
            standard.pids - ranges.map { it.first }.toSet())
    }

    @Test fun readsTheHighByteFirst() {
        assertEquals(1726.0, number(0x0C, "engine.rpm", 0x1A, 0xF8))
        assertEquals(12.5, number(0x42, "electrical.ecuVoltage", 0x30, 0xD4))
        assertEquals(0.0, number(0x06, "fuel.stft1", 128))
    }

    @Test fun splitsTheWarningLightFromTheCount() {
        assertEquals(MeasuredValue.Code(1, "On"), value(0x01, "emissions.mil", 0x83, 7, 0xE5, 0))
        assertEquals(3.0, number(0x01, "emissions.faultCount", 0x83, 7, 0xE5, 0))
        assertEquals(MeasuredValue.Code(0, "Off"), value(0x01, "emissions.mil", 0x03, 7, 0xE5, 0))
    }

    @Test fun keepsNotAvailableApartFromZero() {
        assertEquals(MeasuredValue.NotAvailable, value(0x14, "emissions.oxygen1Trim", 90, 255))
        assertEquals(0.0, number(0x14, "emissions.oxygen1Trim", 90, 128))
        assertEquals(0.45, number(0x14, "emissions.oxygen1", 90, 255), 0.0001)
        assertEquals(MeasuredValue.NotAvailable, value(0x51, "fuel.type", 0))
    }

    @Test fun showsAnUnknownCodeAsItsNumber() {
        assertEquals(MeasuredValue.Code(2, "Closed loop"), value(0x03, "fuel.status", 2, 0))
        assertEquals(MeasuredValue.Code(3, null), value(0x03, "fuel.status", 3, 0))
        assertEquals(MeasuredValue.Code(6, "EOBD"), value(0x1C, "emissions.compliance", 6))
        assertEquals(MeasuredValue.Code(1, "Petrol"), value(0x51, "fuel.type", 1))
    }

    @Test fun namesEachOxygenSensor() {
        fun sensors(mask: Int): List<String> {
            val flags = assertIs<MeasuredValue.Flags>(value(0x13, "emissions.oxygenSensors", mask))
            assertEquals(mask.toLong(), flags.mask)
            return flags.set
        }
        assertEquals(listOf("Bank 1 sensor 2", "Bank 1 sensor 1"), sensors(0x03))
        assertEquals(listOf("Bank 2 sensor 1"), sensors(0x10))
        assertEquals(emptyList(), sensors(0))
    }

    @Test fun namesTheSensorsOfFourBanks() {
        fun sensors(mask: Int) = assertIs<MeasuredValue.Flags>(value(0x1D, "emissions.oxygenSensors4", mask)).set
        assertEquals(listOf("Bank 2 sensor 1", "Bank 1 sensor 2", "Bank 1 sensor 1"), sensors(0x07))
        assertEquals(listOf("Bank 4 sensor 2"), sensors(0x80))
    }

    // Worked out by hand from the published formulas.
    @Test fun readsEveryOxygenSensorApart() {
        for (sensor in 1..8) {
            assertEquals(0.45, number(0x13 + sensor, "emissions.oxygen$sensor", 90, 128), 0.0001)
            assertEquals(-50.0, number(0x13 + sensor, "emissions.oxygen${sensor}Trim", 90, 64))
            assertEquals(MeasuredValue.NotAvailable, value(0x13 + sensor, "emissions.oxygen${sensor}Trim", 90, 255))
            assertEquals(1.0, number(0x23 + sensor, "emissions.lambda$sensor", 0x80, 0, 0x40, 0))
            assertEquals(2.0, number(0x23 + sensor, "emissions.lambda${sensor}Voltage", 0x80, 0, 0x40, 0))
            assertEquals(1.0, number(0x33 + sensor, "emissions.pumpLambda$sensor", 0x80, 0, 0x7F, 0x80))
            assertEquals(-0.5, number(0x33 + sensor, "emissions.pumpCurrent$sensor", 0x80, 0, 0x7F, 0x80))
        }
    }

    @Test fun vapourPressureCanBeBelowZero() {
        assertEquals(-8192.0, number(0x32, "emissions.evapPressure", 0x80, 0))
        assertEquals(-0.25, number(0x32, "emissions.evapPressure", 0xFF, 0xFF))
        assertEquals(8191.75, number(0x32, "emissions.evapPressure", 0x7F, 0xFF))
        assertEquals(MeasuredValue.Code(4, "From outside, or off"), value(0x12, "emissions.secondaryAir", 4))
    }

    // From the adapter's text to values, with several readings in one reply.
    @Test fun worksFromTheRawReply() {
        val pids = listOf(0x0C, 0x0D, 0x05)
        val reply = Protocol.Can11Fast.decode(listOf("7E8 10 08 41 0C 1A F8 0D 00", "7E8 21 05 7B"))
        val answer = ObdDecoder.readings(reply, standard.widths(pids)).single()
        val data = assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answer).value
        assertEquals(listOf(1726.0, 0.0, 83.0),
            pids.map { pid -> (standard.values(pid, data.getValue(pid)).values.single() as MeasuredValue.Number).value })
    }

    @Test fun refusesDataOfTheWrongLength() {
        assertFailsWith<IllegalArgumentException> { standard.values(0x0C, listOf(1)) }
        assertFailsWith<IllegalArgumentException> { standard.values(0x0C, listOf(1, 2, 3)) }
        assertFailsWith<NoSuchElementException> { standard.widths(listOf(0x02)) }
    }

    private fun file(vararg entries: String, format: Int = 1) =
        """{"format": $format, "source": "test", "measurements": [${entries.joinToString()}]}"""
    private fun entry(pid: String = "0D", bytes: Int = 1, value: String = """"id": "a.b", "name": "A", "width": 8, "unit": "x"""") =
        """{"pid": "$pid", "bytes": $bytes, "values": [{$value}]}"""

    @Test fun refusesAFileWithAnyMistake() {
        assertEquals(setOf(0x0D), MeasurementCatalogue.read(file(entry())).pids)
        val base = """"id": "a.b", "name": "A", "width": 8"""
        val bad = listOf(file(entry(), format = 2), file(entry(), entry()), file(entry(), entry("0C")), file(entry("0d")),
            file(entry("20")), file(entry(bytes = 0)), file("""{"pid": "0D", "bytes": 1, "values": []}""")) +
            listOf(base, "$base, \"unit\": \"x\", \"states\": {\"1\": \"On\"}", "$base, \"unit\": \"x\", \"divisor\": 0",
                "$base, \"unit\": \" \"", "$base, \"unit\": \"x\", \"bit\": 1", "$base, \"states\": {\"256\": \"On\"}",
                "$base, \"states\": {\"1\": \"On\"}, \"factor\": 2", "$base, \"flags\": [\"A\"]", "$base, \"unit\": \"x\", \"unti\": \"y\"",
                "$base, \"unit\": \"x\", \"missing\": [-1]").map { file(entry(value = it)) }
        for (text in bad) assertFailsWith<IllegalArgumentException>(text) { MeasurementCatalogue.read(text) }
        val error = assertFailsWith<IllegalArgumentException> { MeasurementCatalogue.read(file(entry(), entry("0C"))) }
        assertTrue("a.b" in error.message.orEmpty())
    }

    @Test fun readsBothFuelSystemsFromASerialReply() {
        val reply = Protocol.Iso9141.decode(listOf("48 6B 10 41 03 02 08 11"))
        val answer = ObdDecoder.readings(reply, standard.widths(listOf(3))).single()
        val data = assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answer).value
        val values = standard.values(3, data.getValue(3))
        assertEquals(MeasuredValue.Code(2, "Closed loop"), values["fuel.status"])
        assertEquals(MeasuredValue.Code(8, "Open loop, system fault"), values["fuel.status2"])
        assertEquals(MeasuredValue.NotAvailable, value(3, "fuel.status2", 2, 0))
        assertEquals(8, standard["fuel.status2"].bit)
        assertEquals(standard["fuel.status"].states, standard["fuel.status2"].states)
    }

    @Test fun checksPayloadBytesBeforeConversion() {
        for (bad in listOf(-1, 256, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { standard.values(1, listOf(0, 0, 0, bad)) }
            assertFailsWith<IllegalArgumentException> { standard["engine.rpm"].value(listOf(0, bad)) }
        }
    }

    @Test fun readsCrossByteFieldsAndFullUnsignedWords() {
        val field = Measurement("test.field", "Field", bit = 4, width = 8, unit = "x")
        assertEquals(MeasuredValue.Number(171.0), field.value(listOf(0x1A, 0xB2)))
        assertFailsWith<IllegalArgumentException> { field.value(listOf(0x1A)) }
        val word = Measurement("test.word", "Word", width = 32, unit = "x")
        assertEquals(MeasuredValue.Number(4294967295.0), word.value(List(4) { 255 }))
    }

    @Test fun layoutsRequireDistinctFieldsAndData() {
        val field = Measurement("test.value", "Value", width = 8, unit = "x")
        assertFailsWith<IllegalArgumentException> { Measurement.Layout(1) {} }
        assertFailsWith<IllegalArgumentException> { Measurement.Layout(0) { add(field) } }
        assertFailsWith<IllegalArgumentException> { Measurement.Layout(1) { add(field); add(field) } }
    }

    @Test fun readsReversedBytesAndSignedNumbers() {
        val word = Measurement("test.word", "Word", bit = 8, width = 16, unit = "x", divisor = 4.0, littleEndian = true)
        assertEquals(MeasuredValue.Number(1726.0), word.value(listOf(0, 0xF8, 0x1A)))
        val signed = Measurement("test.signed", "Signed", width = 16, unit = "x", missing = setOf(0x8000),
            littleEndian = true, signed = true)
        for ((bytes, number) in listOf(listOf(0xFF, 0xFF) to -1.0, listOf(0xFF, 0x7F) to 32767.0, listOf(0, 0) to 0.0))
            assertEquals(MeasuredValue.Number(number), signed.value(bytes))
        assertEquals(MeasuredValue.NotAvailable, signed.value(listOf(0, 0x80)))
        val byte = Measurement("test.byte", "Byte", width = 8, unit = "x", signed = true)
        assertEquals(MeasuredValue.Number(-128.0), byte.value(listOf(0x80)))
        for (bit in listOf(4, 0)) assertFailsWith<IllegalArgumentException> {
            Measurement("test.bad", "Bad", bit = bit, width = if (bit == 0) 8 else 16, unit = "x", littleEndian = true)
        }
        assertFailsWith<IllegalArgumentException> { Measurement("test.bad", "Bad", width = 8, states = mapOf(1L to "On"), signed = true) }
    }

    @Test fun rejectsOverflowAndConflictingDefinitions() {
        val base = """"id": "a.b", "name": "A", "width": 8,"""
        for (extra in listOf(
            """"unit": "x", "bit": 2147483647""",
            """"unit": "x", "factor": 1e308""",
            """"unit": "x", "divisor": 1e-308""",
            """"states": {"1": "On"}, "missing": [1]""",
            """"unit": "x", "missing": [1,1]""",
            """"unit": "x", "confirmed": true""",
            """"stateTable": "unknown"""",
            """"states": {"1": "On"}, "stateTable": "another""""
        )) assertFailsWith<IllegalArgumentException>(extra) { MeasurementCatalogue.read(file(entry(value = "$base $extra"))) }
        assertFailsWith<IllegalArgumentException> { MeasurementCatalogue.read(file()) }
        assertFailsWith<IllegalArgumentException> { MeasurementCatalogue.read(file(entry()).replace("test", " ")) }
    }

    @Test fun protectsDefinitionsAndResultsFromMutation() {
        val labels = mutableListOf("Active")
        val field = Measurement("test.flag", "Flag", width = 1, flags = labels)
        labels.clear()
        val flags = assertIs<MeasuredValue.Flags>(field.value(listOf(128)))
        assertEquals(listOf("Active"), flags.set)
        val local = MeasurementCatalogue.read(file(entry()))
        val results = local.values(13, listOf(1))
        val widths = local.widths(listOf(13))
        assertFailsWith<UnsupportedOperationException> { (local.pids as MutableSet<*>).clear() }
        assertFailsWith<UnsupportedOperationException> { (results as MutableMap<*, *>).clear() }
        assertFailsWith<UnsupportedOperationException> { (widths as MutableMap<*, *>).clear() }
        assertFailsWith<UnsupportedOperationException> { (field.flags as MutableList<*>).clear() }
        assertFailsWith<UnsupportedOperationException> { (flags.set as MutableList<*>).clear() }
        assertFailsWith<UnsupportedOperationException> { (standard["fuel.status"].states as MutableMap<*, *>).clear() }
        assertFailsWith<UnsupportedOperationException> { (standard["fuel.status2"].missing as MutableSet<*>).clear() }
    }
}

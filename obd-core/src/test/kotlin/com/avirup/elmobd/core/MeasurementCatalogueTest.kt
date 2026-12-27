package com.avirup.elmobd.core

import kotlin.test.*

class MeasurementCatalogueTest {
    private val standard = MeasurementCatalogue.standard
    private fun value(pid: Int, id: String, vararg bytes: Int) =
        standard.values(pid, bytes.toList()).entries.single { it.key.id == id }.value
    private fun number(pid: Int, id: String, vararg bytes: Int) =
        assertIs<MeasuredValue.Number>(value(pid, id, *bytes)).value

    @Test fun holdsTheFirst33Readings() = assertEquals(33, standard.pids.size)

    // The lowest and highest values are those of the public PID table, not worked out from the file.
    @Test fun everyNumberCoversItsPublishedRange() {
        val ranges = listOf(
            Triple(0x04, 0.0, 100.0), Triple(0x05, -40.0, 215.0), Triple(0x06, -100.0, 99.22), Triple(0x07, -100.0, 99.22),
            Triple(0x0A, 0.0, 765.0), Triple(0x0B, 0.0, 255.0), Triple(0x0C, 0.0, 16383.75), Triple(0x0D, 0.0, 255.0),
            Triple(0x0E, -64.0, 63.5), Triple(0x0F, -40.0, 215.0), Triple(0x10, 0.0, 655.35), Triple(0x11, 0.0, 100.0),
            Triple(0x1F, 0.0, 65535.0), Triple(0x21, 0.0, 65535.0), Triple(0x2E, 0.0, 100.0), Triple(0x2F, 0.0, 100.0),
            Triple(0x30, 0.0, 255.0), Triple(0x31, 0.0, 65535.0), Triple(0x33, 0.0, 255.0), Triple(0x42, 0.0, 65.535),
            Triple(0x43, 0.0, 25700.0), Triple(0x44, 0.0, 2.0), Triple(0x45, 0.0, 100.0), Triple(0x49, 0.0, 100.0),
            Triple(0x52, 0.0, 100.0), Triple(0x5C, -40.0, 215.0), Triple(0x5E, 0.0, 3276.75))
        for ((pid, low, high) in ranges) {
            val size = standard.widths(listOf(pid)).getValue(pid)
            for ((byte, expected) in listOf(0 to low, 255 to high)) {
                val found = standard.values(pid, List(size) { byte }).values.single()
                assertEquals(expected, assertIs<MeasuredValue.Number>(found).value, 0.005, "%02X".format(pid))
            }
        }
        // The rest are checked one by one below.
        assertEquals(setOf(0x01, 0x03, 0x13, 0x14, 0x1C, 0x51), standard.pids - ranges.map { it.first }.toSet())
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
        assertEquals(MeasuredValue.Flags(listOf("Bank 1 sensor 2", "Bank 1 sensor 1")), value(0x13, "emissions.oxygenSensors", 0x03))
        assertEquals(MeasuredValue.Flags(listOf("Bank 2 sensor 1")), value(0x13, "emissions.oxygenSensors", 0x10))
        assertEquals(MeasuredValue.Flags(emptyList()), value(0x13, "emissions.oxygenSensors", 0))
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
}

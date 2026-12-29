package com.avirup.elmobd.core

import kotlin.test.*

class DiagnosticValuesTest {
    @Test fun twoBytesMakeACode() {
        assertEquals(listOf("P0301", "C1234", "B2ABC", "U0100", "P3FFF"),
            FaultCode.list(listOf(0x03, 0x01, 0x52, 0x34, 0xAA, 0xBC, 0xC1, 0x00, 0x3F, 0xFF)))
        // Zeros fill up a message, and one code can be sent twice.
        assertEquals(listOf("P0420"), FaultCode.list(listOf(0, 0, 4, 0x20, 4, 0x20, 0, 0)))
        assertFailsWith<IllegalArgumentException> { FaultCode.list(listOf(3)) }
    }

    @Test fun onlyKnownStandardCodesAreDescribed() {
        assertEquals("Misfire in cylinder 1", FaultCode.description("P0301"))
        assertNull(FaultCode.description("P1234"))
        for (code in listOf("P1234", "P3012", "C1000", "B2000", "U1000")) assertTrue(FaultCode.isMakersOwn(code), code)
        for (code in listOf("P0301", "P2096", "P3400", "U0100", "C0035")) assertFalse(FaultCode.isMakersOwn(code), code)
        assertTrue(FaultCode.isCode("P0A1F"))
        assertFalse(FaultCode.isCode("P4000"))
    }

    @Test fun readinessNamesOnlyTheChecksOfThisCar() {
        // Light on, two codes, a petrol engine. The catalyst and the fuel system are not ready.
        val petrol = Readiness(listOf(0x82, 0x27, 0x61, 0x01))
        assertTrue(petrol.warningLight)
        assertEquals(2, petrol.count)
        assertEquals(listOf("Misfire" to true, "Fuel system" to false, "Components" to true, "Catalyst" to false,
            "Oxygen sensor" to true, "Oxygen sensor heater" to true), petrol.checks.map { it.name to it.complete })
        // Bits 2 and 4 are reserved for a diesel.
        val diesel = Readiness(listOf(0, 0x08, 0xFF, 0))
        assertFalse(diesel.warningLight)
        assertEquals(6, diesel.checks.size)
        assertEquals("NMHC catalyst", diesel.checks.first().name)
        assertFailsWith<IllegalArgumentException> { Readiness(listOf(0, 0, 0)) }
    }

    @Test fun testResultsHaveUnitsAndLimits() {
        fun one(vararg record: Int) = MonitorResult.list(record[0], record.toList()).single()
        val good = one(0x21, 1, 0x0B, 0x01, 0xF4, 0, 0, 0x03, 0xE8)
        assertEquals(listOf(0.5, 0.0, 1.0), listOf(good.value, good.low, good.high).map { Math.round(it * 1000) / 1000.0 })
        assertEquals("V", good.unitText)
        assertEquals("Catalyst, bank 1", good.name)
        assertEquals(true, good.passed)
        assertEquals(false, one(0x01, 1, 0x0B, 0x04, 0, 0, 0, 0x03, 0xE8).passed)
        // Units above 80 hold negative numbers.
        val negative = one(0xA2, 1, 0x81, 0xFF, 0xFE, 0xFF, 0xF0, 0, 0)
        assertEquals(-2.0, negative.value)
        assertEquals(true, negative.passed)
        assertEquals("Misfire, cylinder 1", negative.name)
        // Only zeros mean that the test has not finished. An unknown unit has no name.
        assertNull(one(0x21, 1, 0x0B, 0, 0, 0, 0, 0, 0).passed)
        assertNull(one(0x21, 1, 0x7F, 0, 1, 0, 0, 0, 2).unitText)
        assertEquals("Oxygen sensor, bank 2 sensor 1", one(0x05, 1, 1, 0, 1, 0, 0, 0, 2).name)
    }

    @Test fun ecuInformationIsReadOnlyWhenItIsText() {
        val name = "ECM".map { it.code } + 0 + "-EngineControl".map { it.code } + listOf(0, 0)
        assertEquals("ECM-EngineControl", EcuInfo.name(name))
        assertNull(EcuInfo.name(listOf(0, 0)))
        assertNull(EcuInfo.name(listOf(0x41, 0xFF)))
        assertEquals(listOf("1234ABCD", "00000001"), EcuInfo.verification(listOf(0x12, 0x34, 0xAB, 0xCD, 0, 0, 0, 1)))
    }
}

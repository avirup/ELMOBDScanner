package com.avirup.elmobd.core

import kotlin.test.*

class ObdDecoderTest {
    private val can = Protocol.Can11Fast
    private val kwp = Protocol.KwpFastStart
    private fun hex(bytes: List<Int>) = bytes.joinToString("") { "%02X".format(it) }

    // A short name for each answer, so a test can compare them.
    private fun <T> List<EcuAnswer<T>>.text(show: (T) -> String) = map {
        it.ecu + " " + when (it) {
            is EcuAnswer.Data -> show(it.value)
            is EcuAnswer.Refused -> "refused %02X".format(it.code)
            is EcuAnswer.Waiting -> "waiting"
            is EcuAnswer.Damaged -> "damaged"
            is EcuAnswer.Mismatch -> "mismatch"
        }
    }
    private fun readings(protocol: Protocol, widths: Map<Int, Int>, vararg lines: String) =
        ObdDecoder.readings(protocol.decode(lines.toList()), widths)
            .text { found -> found.entries.joinToString(" ") { "%02X=".format(it.key) + hex(it.value) } }
    private fun calibration(protocol: Protocol, vararg lines: String, width: Int = 16) =
        ObdDecoder.vehicleInfo(protocol.decode(lines.toList()), 4, width).text { it.joinToString(" ", transform = ::hex) }
    private fun kwpLine(data: String, ecu: Int = 0x10): String {
        val bytes = data.split(" ").map { it.toInt(16) }
        val body = listOf(0x80 + bytes.size, 0xF1, ecu) + bytes
        return (body + (body.sum() and 0xFF)).joinToString(" ") { "%02X".format(it) }
    }

    private val firstPage = mapOf(0x00 to 4)

    @Test fun keepsEachEcuApart() {
        assertEquals(listOf("7E8 00=BE3FB813", "7E9 00=80108000"),
            readings(can, firstPage, "7E8 06 41 00 BE 3F B8 13 00", "7E9 06 41 00 80 10 80 00 00"))
        assertEquals(listOf("10 00=BE3EB811", "18 00=80108000"), readings(Protocol.J1850Vpw, firstPage,
            "48 6B 10 41 00 BE 3E B8 11 FA", "48 6B 18 41 00 80 10 80 00 C0"))
    }

    @Test fun splitsSeveralReadings() {
        val widths = mapOf(0x0C to 2, 0x0D to 1, 0x05 to 1)
        assertEquals(listOf("7E8 0C=1AF8 0D=00 05=7B"), readings(can, widths, "7E8 10 08 41 0C 1A F8 0D 00", "7E8 21 05 7B"))
        // The ECU left out one that it does not support.
        assertEquals(listOf("7E8 0C=1AF8 05=7B"), readings(can, widths, "7E8 06 41 0C 1A F8 05 7B"))
        // Cut, repeated, or with a byte too many.
        for (line in listOf("7E8 03 41 0C 1A", "7E8 05 41 0D 00 0D 01", "7E8 04 41 0D 00 99", "7E8 01 41"))
            assertEquals(listOf("7E8 damaged"), readings(can, widths, line), line)
    }

    // RPM 00 F8. Without its zero byte, the checksum of protocol 3 is still right.
    @Test fun lengthCheckCatchesALostZeroByte() {
        val rpm = mapOf(0x0C to 2)
        assertEquals(listOf("10 0C=00F8"), readings(Protocol.Iso9141, rpm, "48 6B 10 41 0C 00 F8 08"))
        assertEquals(listOf("10 damaged"), readings(Protocol.Iso9141, rpm, "48 6B 10 41 0C F8 08"))
    }

    @Test fun tellsRefusalWaitingAndMismatchApart() {
        val rpm = mapOf(0x0C to 2)
        val waiting = "7E8 03 7F 01 78"
        assertEquals(listOf("7E8 refused 12"), readings(can, rpm, "7E8 03 7F 01 12"))
        assertEquals(listOf("7E8 waiting"), readings(can, rpm, waiting))
        assertEquals(listOf("7E8 refused 22"), readings(can, rpm, waiting, "7E8 03 7F 01 22"))
        assertEquals(listOf("7E8 0C=1AF8"), readings(can, rpm, waiting, "7E8 04 41 0C 1A F8"))
        assertEquals(listOf("7E8 damaged"), readings(can, rpm, waiting, "7E8 04 41 0C 1A"))
        assertEquals(listOf("7E8 damaged"), readings(can, rpm, "7E8 02 7F 01"))
        for (other in listOf("7E8 03 41 0D 00", "7E8 03 7F 09 12", "7E8 04 49 0C 1A F8")) {
            assertEquals(listOf("7E8 mismatch"), readings(can, rpm, other), other)
            // Even beside a good answer, because the two may be out of step.
            assertEquals(listOf("7E8 mismatch"), readings(can, rpm, "7E8 04 41 0C 1A F8", other), other)
        }
    }

    @Test fun silenceIsNotAnAnswer() {
        assertTrue(readings(can, firstPage, "NO DATA").isEmpty())
        assertTrue(readings(can, firstPage).isEmpty())
    }

    // Data sheet: calibration IDs from two ECUs, mixed together. The last byte of the first ECU is padding.
    @Test fun readsCalibrationsOnCan() {
        assertEquals(listOf("7E8 35363032383934394143000000000000", "7E9 35363032383935344143000000000000"), calibration(can,
            "7E8 10 13 49 04 01 35 36 30", "7E8 21 32 38 39 34 39 41 43", "7E9 10 13 49 04 01 35 36 30",
            "7E8 22 00 00 00 00 00 00 31", "7E9 21 32 38 39 35 34 41 43", "7E9 22 00 00 00 00 00 00 00"))
        // Two items of two bytes, then a count that does not fit.
        assertEquals(listOf("7E8 4142 4344"), calibration(can, "7E8 07 49 04 02 41 42 43 44", width = 2))
        assertEquals(listOf("7E8 damaged"), calibration(can, "7E8 07 49 04 01 41 42 43 44", width = 2))
    }

    @Test fun joinsNumberedParts() {
        val a = kwpLine("49 04 01 41 42 43 44")
        val b = kwpLine("49 04 02 45 46 47 48")
        val other = kwpLine("49 04 01 31 32 33 34", 0x18)
        assertEquals(listOf("10 4142434445464748"), calibration(kwp, a, b, width = 8))
        assertEquals(listOf("10 41424344 45464748", "18 31323334"), calibration(kwp, a, other, b, width = 4))
        for (lines in listOf(listOf(a), listOf(b), listOf(b, a), listOf(a, a, b), listOf(a, b.dropLast(1), b), listOf(a, "?", b), listOf(a, b, "BUFFER FULL")))
            assertEquals(listOf("10 damaged"), calibration(kwp, *lines.toTypedArray(), width = 8), "$lines")
    }

    @Test fun dropsOnlyZerosInFrontOfANumberedItem() {
        assertEquals(listOf("10 414243"), calibration(kwp, kwpLine("49 04 01 00 41 42 43"), width = 3))
        assertEquals(listOf("10 damaged"), calibration(kwp, kwpLine("49 04 01 41 42 43 00"), width = 3))
    }

    @Test fun printingAnAnswerShowsNoData() {
        val answer = ObdDecoder.readings(can.decode(listOf("7E8 06 41 00 BE 3F B8 13 00")), firstPage).single()
        // A printed map would show "PID=[bytes]".
        assertFalse("=" in "$answer", "$answer")
    }

    @Test fun mergesOnlyCompleteMessagesAndReplacesEachPidSeparately() {
        val widths = mapOf(0x0C to 2, 0x0D to 1)
        assertEquals(listOf("7E8 0C=0000 0D=2A", "7E9 0D=01"), readings(can, widths,
            "7E8 04 41 0C 12 34", "7E9 03 41 0D 01", "7E8 03 41 0D 2A", "7E8 04 41 0C 00 00",
            "7E8 05 41 0D 33 0C 12", "7E8 04 41 0C 12"))
    }

    @Test fun distinguishesDamageFromAnUnexpectedFirstPid() {
        val widths = mapOf(0x0D to 1)
        for (line in listOf("7E8 01 7F", "7E8 02 7F 01", "7E8 05 41 0D 01 05 42"))
            assertEquals(listOf("7E8 damaged"), readings(can, widths, line))
        assertEquals(listOf("7E8 mismatch"), readings(can, widths, "7E8 03 41 05 42"))
    }

    @Test fun rejectsInvalidRequestsEvenWhenSilent() {
        val reply = can.decode(emptyList())
        assertFailsWith<IllegalArgumentException> { ObdDecoder.readings(reply, emptyMap()) }
        for (bad in listOf(-1, 0, 4094, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { ObdDecoder.readings(reply, mapOf(12 to bad)) }
            assertFailsWith<IllegalArgumentException> { ObdDecoder.vehicleInfo(reply, 4, bad) }
        }
        for (bad in listOf(-1, 256)) {
            assertFailsWith<IllegalArgumentException> { ObdDecoder.readings(reply, mapOf(bad to 1)) }
            assertFailsWith<IllegalArgumentException> { ObdDecoder.vehicleInfo(reply, bad, 1) }
        }
        assertFailsWith<IllegalArgumentException> { ObdDecoder.readings(reply, mapOf(0 to 3)) }
        assertFailsWith<IllegalArgumentException> { ObdDecoder.vehicleInfo(reply, 0, 4) }
        assertFailsWith<IllegalArgumentException> { ObdDecoder.vehicleInfo(kwp.decode(emptyList()), 4, 1021) }
    }

    @Test fun restartsAfterDamageOnlyAtANewFirstPart() {
        val a = kwpLine("49 04 01 41 42 43 44")
        val b = kwpLine("49 04 02 45 46 47 48")
        val complete = listOf("10 4142434445464748")
        for (bad in listOf("?", a.dropLast(1))) {
            assertEquals(complete, calibration(kwp, bad, a, b, width = 8))
            assertEquals(complete, calibration(kwp, a, bad, a, b, width = 8))
            assertEquals(listOf("10 damaged"), calibration(kwp, a, bad, b, width = 8))
            assertEquals(listOf("10 damaged"), calibration(kwp, a, b, bad, width = 8))
        }
        val other = kwpLine("49 04 01 11 22 33 44", 0x18).dropLast(1)
        assertEquals(complete + "18 damaged", calibration(kwp, a, other, b, width = 8))
    }

    @Test fun matchesVehicleInformationSupportWithoutACount() {
        for (reply in listOf(can.decode(listOf("7E8 06 49 00 80 00 00 01")),
            kwp.decode(listOf(kwpLine("49 00 80 00 00 01"))))) {
            val answer = ObdDecoder.vehicleInfoSupport(reply).single()
            val bitmap = assertIs<EcuAnswer.Data<SupportBitmap>>(answer).value
            assertEquals(setOf(1), bitmap.pids)
            assertEquals(0x20, bitmap.nextPage)
        }
        assertIs<EcuAnswer.Damaged>(ObdDecoder.vehicleInfoSupport(can.decode(listOf("7E8 05 49 00 80 00 00"))).single())
        assertIs<EcuAnswer.Mismatch>(ObdDecoder.vehicleInfoSupport(can.decode(listOf("7E8 06 41 00 80 00 00 01"))).single())
    }

    @Test fun completedAnswersCannotBeEdited() {
        val reply = can.decode(listOf("7E8 03 41 0D 00"))
        assertEquals(can, reply.protocol)
        val answers = ObdDecoder.readings(reply, mapOf(13 to 1))
        val data = assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answers.single()).value
        assertFailsWith<UnsupportedOperationException> { (answers as MutableList<*>).clear() }
        assertFailsWith<UnsupportedOperationException> { (data as MutableMap<*, *>).clear() }
        assertFailsWith<UnsupportedOperationException> { (data.getValue(13) as MutableList<*>).clear() }
    }
}
